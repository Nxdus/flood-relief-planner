# References

The model this project implements:

> Phutthanawong, K., Irohara, T., Hridi, I. J., & Boonmee, C. (2026). Fuzzy multimodal vehicle routing for
> last-mile flood relief: A scenario-based model for Chiang Mai. *Engineering and Applied Science Research*,
> 53(4), 505–518. https://doi.org/10.64960/easr.2026.265202

Download the PDF to `docs/14-812-25.pdf` for local reading. It is git-ignored, so it is not published in this public repo.

## What the repo takes from the paper

| Paper | Where |
| --- | --- |
| Table 4 depots, Table 5 modes / kit / scenarios, Tables 2–3 (nodes 2–10, scenarios 1–3) | sample dataset `apps/backend/src/main/resources/sample-data/chiang-mai-2024.sql` (optional, loaded via API) |
| Table 6 results (α = 0.5) | acceptance checks in `class-diagram.md` |

## Data still missing

These are not printed in full in the paper. Get them from the authors or digitise them from Figures 3–4:

- Nodes 11–26: households and water levels for scenarios 4–5
- Community names and centroids (lat/lon)
- Road network: arcs, distances, one-way and flooded-bridge restrictions per mode
- Formula for the response-time coefficient
- The trip set |K| used for each scenario. Only Scenario 4 is given (18, §5.4)

CSV templates for importing them are in `docs/data/`.

## Map data

Coordinates, road distances and one-way rules come from OpenStreetMap. See "Map / OpenStreetMap" in `class-diagram.md`.

- Road data: © OpenStreetMap contributors, available under the Open Database License (ODbL), https://www.openstreetmap.org/copyright
- Extract: Geofabrik, Thailand → `northern-zone-latest.osm.pbf`. Save it to `data/osm/`, which is git-ignored.
- Household counts and water levels are not in OSM. They still come from the paper or the authors.
