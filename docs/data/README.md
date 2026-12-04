# Data import templates

The rows in these templates only show the format. They are **not real data**, so delete them before you import.

- **`road-links.template.csv`** is used with `POST /api/road-links/import`.
  - `mode` is a mode code.
  - Leave `scenarioName` empty when the link applies to every scenario.
  - A row that names a scenario overrides the default link for that scenario only, for example a bridge that floods.
- **`scenario-communities.template.csv`** is used with `POST /api/scenario-communities/import`.
  - The scenario named in `scenarioName` must already exist.
  - If `nodeNo` is new, a community node is created. If it already exists, its name and coordinates are updated.
  - The household count and water level for that scenario are then created or updated.
