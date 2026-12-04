"""Build 1° flood terrain tiles for Thailand from FABDEM and an OpenStreetMap water mask.

FABDEM (bare-earth Copernicus GLO-30, buildings and forests removed) is read straight from the
University of Bristol archives with HTTP range requests, so only the tiles touching Thailand are
downloaded. Existing output tiles are skipped, so an interrupted run can be resumed.
"""

import argparse
import gzip
import io
import json
import math
import struct
import time
import urllib.request
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import numpy as np
import osmium
import rasterio
from rasterio.features import rasterize
from rasterio.transform import from_origin

FABDEM_URL = "https://data.bris.ac.uk/datasets/s5hqmjcdj8yo2ibzi9b4ew3sn/{}_FABDEM_V1-2.zip"
TILE_CELLS = 3600
# FABDEM is pixel-is-point: cell centres fall on whole arc-seconds, edges half a cell outside.
HALF_CELL = 0.5 / TILE_CELLS
WATER_KINDS = {"river", "canal", "oxbow", "lake", "reservoir"}
LINE_WATERWAYS = {"river", "canal"}
HEADERS = {"User-Agent": "flood-terrain-tiles/1.0"}


def fetch(url, start, end, attempts=4):
    request = urllib.request.Request(url, headers={**HEADERS, "Range": f"bytes={start}-{end}"})
    for attempt in range(attempts):
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                data = response.read()
            if len(data) == end - start + 1:
                return data
        except OSError:
            if attempt == attempts - 1:
                raise
        time.sleep(2 ** attempt)
    raise OSError(f"Incomplete range {start}-{end} from {url}")


class RemoteFile(io.RawIOBase):
    """Seekable read-only view of an HTTP resource, enough for zipfile to read the directory."""

    def __init__(self, url):
        self.url = url
        self.position = 0
        head = urllib.request.Request(url, method="HEAD", headers=HEADERS)
        with urllib.request.urlopen(head, timeout=60) as response:
            self.size = int(response.headers["Content-Length"])

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.position

    def seek(self, offset, whence=io.SEEK_SET):
        base = {io.SEEK_SET: 0, io.SEEK_CUR: self.position, io.SEEK_END: self.size}[whence]
        self.position = base + offset
        return self.position

    def readinto(self, buffer):
        if self.position >= self.size:
            return 0
        end = min(self.position + len(buffer), self.size) - 1
        data = fetch(self.url, self.position, end)
        buffer[:len(data)] = data
        self.position += len(data)
        return len(data)


class Archive:
    def __init__(self, url):
        self.url = url
        with zipfile.ZipFile(io.BufferedReader(RemoteFile(url), 1 << 16)) as archive:
            self.members = {info.filename: info for info in archive.infolist()}

    def read(self, name):
        info = self.members.get(name)
        if info is None:
            return None
        if info.compress_type != zipfile.ZIP_STORED:
            raise ValueError(f"{name} is compressed; expected a stored GeoTIFF")
        header = fetch(self.url, info.header_offset, info.header_offset + 29)
        name_length, extra_length = struct.unpack("<HH", header[26:30])
        start = info.header_offset + 30 + name_length + extra_length
        return fetch(self.url, start, start + info.compress_size - 1)


def tile_name(lat, lon):
    return f"N{lat:02d}E{lon:03d}"


def archive_name(lat, lon):
    lat0, lon0 = lat // 10 * 10, lon // 10 * 10
    return f"N{lat0:02d}E{lon0:03d}-N{lat0 + 10:02d}E{lon0 + 10:03d}"


def read_poly(path):
    """Outer rings of an Osmosis .poly boundary (Geofabrik publishes one per extract)."""
    rings, ring, skip = [], None, False
    lines = [line.strip() for line in path.read_text().splitlines()][1:]
    for line in lines:
        if not line:
            continue
        if ring is None:
            if line == "END":
                break
            ring, skip = [], line.startswith("!")
        elif line == "END":
            if not skip and len(ring) >= 3:
                rings.append(ring)
            ring = None
        else:
            lon, lat = map(float, line.split()[:2])
            ring.append((lon, lat))
    if not rings:
        raise ValueError(f"No boundary rings in {path}")
    return rings


def covered_tiles(rings):
    points = [point for ring in rings for point in ring]
    west, east = math.floor(min(p[0] for p in points)), math.ceil(max(p[0] for p in points))
    south, north = math.floor(min(p[1] for p in points)), math.ceil(max(p[1] for p in points))
    if south < 0 or west < 0:
        raise ValueError("Only northern and eastern hemisphere tiles are supported")
    mask = rasterize(
        [{"type": "Polygon", "coordinates": [ring]} for ring in rings],
        out_shape=(north - south, east - west),
        transform=from_origin(west, north, 1, 1),
        all_touched=True,
    )
    return [(north - 1 - row, west + column) for row, column in zip(*np.nonzero(mask))]


def water_shapes(osm):
    """River and canal centerlines plus mapped river, lake and reservoir areas."""
    factory = osmium.geom.GeoJSONFactory()
    shapes = []
    processor = (osmium.FileProcessor(osm).with_locations().with_areas()
                 .with_filter(osmium.filter.KeyFilter("waterway", "natural", "water", "landuse")))
    for item in processor:
        tags = item.tags
        try:
            if item.is_area():
                if not (tags.get("waterway") == "riverbank" or tags.get("landuse") == "reservoir"
                        or (tags.get("natural") == "water" and tags.get("water") in WATER_KINDS)):
                    continue
                geometry = json.loads(factory.create_multipolygon(item))
            elif item.is_way() and tags.get("waterway") in LINE_WATERWAYS:
                points = [(node.lon, node.lat) for node in item.nodes if node.location.valid()]
                if len(points) < 2:
                    continue
                geometry = {"type": "LineString", "coordinates": points}
            else:
                continue
        except RuntimeError:
            continue  # broken geometry in the extract
        shapes.append((bounds(geometry), geometry))
    if not shapes:
        raise ValueError(f"No rivers, canals or water areas found in {osm}")
    return shapes


def bounds(geometry):
    coordinates = np.array(list(flatten(geometry["coordinates"])))
    return coordinates[:, 0].min(), coordinates[:, 1].min(), coordinates[:, 0].max(), coordinates[:, 1].max()


def flatten(coordinates):
    if isinstance(coordinates[0], (int, float)):
        yield coordinates
        return
    for part in coordinates:
        yield from flatten(part)


def build_tile(lat, lon, archive, shapes, output):
    name = tile_name(lat, lon)
    target = output / f"{name}.bin.gz"
    if target.exists():
        return f"{name}: exists"
    data = archive.read(f"{name}_FABDEM_V1-2.tif")
    if data is None:
        return f"{name}: not in FABDEM (sea)"
    with rasterio.MemoryFile(data) as memory, memory.open() as source:
        transform = source.transform
        if (source.width, source.height) != (TILE_CELLS, TILE_CELLS) \
                or not math.isclose(transform.a, 1 / TILE_CELLS, rel_tol=1e-6) \
                or not math.isclose(transform.e, -1 / TILE_CELLS, rel_tol=1e-6) \
                or not math.isclose(transform.c, lon - HALF_CELL, abs_tol=1e-7) \
                or not math.isclose(transform.f, lat + 1 + HALF_CELL, abs_tol=1e-7):
            raise ValueError(f"{name}: unexpected grid {source.width}×{source.height} {transform}")
        elevation = source.read(1)
        nodata = source.nodata

    valid = np.isfinite(elevation)
    if nodata is not None:
        valid &= elevation != nodata
    heights = np.where(valid, np.clip(np.rint(elevation * 10), -32767, 32767), -32768).astype(">i2")

    west, north = lon - HALF_CELL, lat + 1 + HALF_CELL
    south, east = north - 1, west + 1
    nearby = [geometry for (x0, y0, x1, y1), geometry in shapes
              if x1 >= west and x0 <= east and y1 >= south and y0 <= north]
    water = rasterize(nearby, out_shape=heights.shape, all_touched=True,
                      transform=from_origin(west, north, 1 / TILE_CELLS, 1 / TILE_CELLS),
                      dtype="uint8") if nearby else np.zeros(heights.shape, "uint8")

    partial = target.with_suffix(".part")
    with partial.open("wb") as handle, gzip.GzipFile(fileobj=handle, filename="", mode="wb",
                                                     mtime=0, compresslevel=6) as grid:
        grid.write(struct.pack(">4siiddd", b"FLD1", TILE_CELLS, TILE_CELLS,
                               west, north, 1 / TILE_CELLS))
        grid.write(heights.tobytes())
        grid.write(water.tobytes())
    partial.replace(target)
    return f"{name}: {int(water.sum())} water cells"


def prepare(boundary, osm, output, workers):
    output.mkdir(parents=True, exist_ok=True)
    tiles = sorted(covered_tiles(read_poly(boundary)))
    pending = [tile for tile in tiles if not (output / f"{tile_name(*tile)}.bin.gz").exists()]
    print(f"{len(tiles)} tiles cover the boundary, {len(pending)} to build")
    if not pending:
        return
    print("Reading water features from OSM…")
    shapes = water_shapes(osm)
    print(f"{len(shapes)} water features")
    archives = {name: Archive(FABDEM_URL.format(name))
                for name in sorted({archive_name(*tile) for tile in pending})}
    with ThreadPoolExecutor(workers) as executor:
        jobs = [executor.submit(build_tile, lat, lon, archives[archive_name(lat, lon)], shapes, output)
                for lat, lon in pending]
        for index, job in enumerate(jobs, 1):
            print(f"[{index}/{len(jobs)}] {job.result()}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--boundary", type=Path, required=True, help="Osmosis .poly, e.g. Geofabrik thailand.poly")
    parser.add_argument("--osm", type=Path, required=True, help="OSM extract, e.g. thailand-latest.osm.pbf")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--workers", type=int, default=4)
    args = parser.parse_args()
    prepare(args.boundary, str(args.osm), args.output, args.workers)
