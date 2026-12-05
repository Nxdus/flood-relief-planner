# References

The model this project implements:

> Phutthanawong, K., Irohara, T., Hridi, I. J., & Boonmee, C. (2026). Fuzzy multimodal vehicle routing for
> last-mile flood relief: A scenario-based model for Chiang Mai. *Engineering and Applied Science Research*,
> 53(4), 505–518. https://doi.org/10.64960/easr.2026.265202

Download the PDF to `docs/14-812-25.pdf` for local reading. It is git-ignored, so it is not published in this public repo.

## What the repo takes from the paper

| Paper | Where |
| --- | --- |
| Table 4 depots, Table 5 modes / kit / scenarios, Tables 2–3 (all rows with both households and water level), drone launch point D (Figure 7) | sample dataset `apps/backend/src/main/resources/sample-data/chiang-mai-2024.sql` (optional, loaded via API) |
| Table 6 results (α = 0.5) | acceptance checks in `class-diagram.md` |

## Data the user provides

Nothing below blocks development, because no data is hard-coded. The paper prints this data only in part, so it is
needed only to re-run Scenarios 4–5 and compare the results with the paper.

| Data | How it gets into the system |
| --- | --- |
| Community and launch point locations (lat/lon) | Seeded nodes have approximate coordinates from Figure 4 (point D from Figure 7) aligned to OSM landmarks. Place new nodes or adjust the coordinates with `PATCH /api/nodes/{id}/location`. Figures 7–8 show the drone point `D` |
| Road distances and one-way rules | Computed from OSM when the sample data loads (if `OSM_PBF_PATH` is set) or by `POST /api/road-links/compute` once nodes have coordinates |
| Flooded bridges per scenario | Added by hand as scenario-specific road links with `accessible = false`. OSM does not know flood extent |
| Households for Scenario 4 nodes 11–13 and Scenario 5 nodes 11–25 | Entered on the scenario page or imported as CSV. Figure 3 gives water levels for those nodes. Household counts require the authors' dataset or population records matched to each scenario's flood extent |
| Trip set \|K\| | Run input `maxTrips` (default 50). The paper gives only Scenario 4 (18, §5.4) |

Decided without paper data: the response-time coefficient multiplies travel time, because the paper gives no formula.

CSV templates for importing are in `docs/data/`.

## Map data

Coordinates, road distances and one-way rules come from OpenStreetMap. See "Map / OpenStreetMap" in `class-diagram.md`.

- Road data: © OpenStreetMap contributors, available under the Open Database License (ODbL), https://www.openstreetmap.org/copyright
- Extract: Geofabrik, Thailand → `northern-zone-latest.osm.pbf`. Save it to `data/osm/`, which is git-ignored.
- Household counts and water levels are not in OSM. Users enter them (see the table above).

## Estimated flood extent

The model works anywhere in Thailand. It estimates water-surface elevations from the bare-earth
FABDEM elevation plus the reported water depth at located, flooded communities. It interpolates
those elevations by inverse-square distance, using observations within 1 km of each cell. Each
reading's water surface falls from its reported level to its own ground level at 1 km (by the
squared distance fraction), and the resulting depth is also scaled by 1 − (d / 1 km)², where d is
the distance to the nearest reading. Depth therefore fades to zero at 1 km on rising and falling
ground, and the outline follows rising terrain. It selects low terrain connected by shared cell edges to a mapped river, canal, lake or reservoir,
and excludes those water cells from the footprint. Communities whose terrain windows overlap
are estimated together; distant groups are estimated separately and merged. The GeoJSON outline
suppresses isolated patches and holes smaller than 1.5 cells and simplifies the boundary by up to
0.8 cell. The result responds to scenario community-depth changes. The P.1 gauge range is separate
from the model's EGM2008 vertical datum.

Flood depths are the estimated local water surface minus the terrain elevation. The map
uses three non-overlapping GeoJSON bands, below 0.5 m, 0.5 to below 1 m, and 1 m or more.
Before classifying display colors, two 3×3 median passes smooth depths among adjacent, flooded
land cells. Dry gaps and water cells are excluded from the smoothing, and the overall footprint
comes from the original depth calculation. District markers show the original district inputs
on the same color scale.

This is a 1 arc-second (about 30 m) terrain-screening estimate. FABDEM removes buildings and
forests from Copernicus GLO-30, but it omits hydraulic flow, timing, embankments narrower than a
cell and drainage. The estimate is limited to the area supported by observations. Coastal surge
is not modelled because the sea is not part of the water mask.

### Terrain tiles

The backend reads 1° tiles from `FLOOD_TILES_DIR` (default `data/flood-tiles` at the repository
root). The tiles are not committed. Build them once (80 land tiles, about 1.1 GB):

```sh
curl -L -o data/osm/thailand-latest.osm.pbf https://download.geofabrik.de/asia/thailand-latest.osm.pbf
curl -L -o data/osm/thailand.poly https://download.geofabrik.de/asia/thailand.poly
pip install rasterio osmium numpy
python scripts/prepare-thailand-flood-tiles.py --boundary data/osm/thailand.poly   --osm data/osm/thailand-latest.osm.pbf --output data/flood-tiles
```

The script reads only the needed GeoTIFFs from the FABDEM archives with HTTP range requests and
skips tiles that already exist, so it can be rerun after an interruption.

Elevation: Hawker, L., Uhe, P., Paulo, L., Sosa, J., Savage, J., Sampson, C., & Neal, J. (2022).
A 30 m global map of elevation with forests and buildings removed. *Environmental Research
Letters*, 17, 024016. https://doi.org/10.1088/1748-9326/ac4d4f · Data: FABDEM V1-2,
University of Bristol, https://doi.org/10.5523/bris.s5hqmjcdj8yo2ibzi9b4ew3sn, licensed
[CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/) (non-commercial use only).
FABDEM is derived from Copernicus GLO-30 © DLR e.V. 2010-2014 and © Airbus Defence and Space GmbH
2014-2018 provided under COPERNICUS by the European Union and ESA; all rights reserved.

The water mask uses © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)
under the Open Database License (ODbL): `waterway=river|canal` lines, `waterway=riverbank`,
`landuse=reservoir`, and `natural=water` with `water=river|canal|oxbow|lake|reservoir`.
