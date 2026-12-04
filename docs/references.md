# References

The model this project implements:

> Phutthanawong, K., Irohara, T., Hridi, I. J., & Boonmee, C. (2026). Fuzzy multimodal vehicle routing for
> last-mile flood relief: A scenario-based model for Chiang Mai. *Engineering and Applied Science Research*,
> 53(4), 505–518. https://doi.org/10.64960/easr.2026.265202

Download the PDF to `docs/14-812-25.pdf` for local reading. It is git-ignored, so it is not published in this public repo.

## What the repo takes from the paper

| Paper | Where |
| --- | --- |
| Table 4 depots, Table 5 modes / kit / scenarios, Tables 2–3 (all rows with both households and water level) | sample dataset `apps/backend/src/main/resources/sample-data/chiang-mai-2024.sql` (optional, loaded via API) |
| Table 6 results (α = 0.5) | acceptance checks in `class-diagram.md` |

## Data the user provides

Nothing below blocks development, because no data is hard-coded. The paper prints this data only in part, so it is
needed only to re-run Scenarios 4–5 and compare the results with the paper.

| Data | How it gets into the system |
| --- | --- |
| Community and launch point locations (lat/lon) | Seeded nodes have approximate coordinates from Figure 4 aligned to OSM landmarks. Place new nodes or adjust the coordinates with `PATCH /api/nodes/{id}/location`. Figures 7–8 show the drone point `D` |
| Road distances and one-way rules | Computed from OSM by `POST /api/road-links/compute` once nodes have coordinates |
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
