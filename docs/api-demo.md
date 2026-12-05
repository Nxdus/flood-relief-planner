# Try the API with the paper demo

The only sample dataset is the Chiang Mai case study from the paper (`chiang-mai-2024`): two depots, ten communities,
the drone launch point D (Figure 7), the truck/boat/drone modes, the relief kit, and Scenarios 1–5. Coordinates are
approximate (georeferenced from Figures 4 and 7). Set `OSM_PBF_PATH` before you load the data, so the backend computes
TRUCK and BOAT links along OSM roads and waterways and the route lines follow the streets.

With the Docker Compose database and Spring Boot running, open a separate PowerShell window:

```powershell
$api = 'http://localhost:8080/api'
Invoke-RestMethod "$api/sample-data"
Invoke-RestMethod "$api/sample-data/chiang-mai-2024" -Method Post -ContentType 'application/json' -Body '{}'
```

The response counts what was loaded. `roadLinks` is 312 with an OSM extract (13 located nodes × 12 × 2 modes) and 0
without one. A `409 CONFLICT` means planning data is already present; `{"replace":true}` deletes all planning data
and runs first ([API contract](api.md#sample-data)). Without OSM, add links by CSV or call `POST /api/road-links/compute`
later.

## Solve a scenario

```powershell
$scenario = Invoke-RestMethod "$api/scenarios" | Where-Object name -eq 'Scenario 2'
Invoke-RestMethod "$api/scenarios/$($scenario.id)/demand?alpha=0.5"

$request = @{ scenarioId = $scenario.id; alpha = 0.5; solver = 'MILP'; timeLimitS = 60 }
$run = Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body ($request | ConvertTo-Json)
do {
    Start-Sleep -Milliseconds 500
    $result = Invoke-RestMethod "$api/runs/$($run.id)"
} while ($result.status -in 'QUEUED', 'RUNNING')
$result | ConvertTo-Json -Depth 8
Invoke-RestMethod "$api/runs/$($run.id)/geojson" | ConvertTo-Json -Depth 12
```

Kit totals at α = 0.5 match Table 6: 151, 1,012 and 1,361 kits for Scenarios 1–3, all by truck. Scenario 4 uses
boats for communities above 0.6 m, but it covers only 9 of the paper's 12 communities. Travel times differ from the
paper because distances come from OSM and the coordinates are approximate.

## Boat-drone test (§5.2)

Add `$request.modes = @('BOAT', 'DRONE')` (or `TRUCK`, `BOAT`, `DRONE`) to let drones fly from launch point D. The drone
carries one kit per trip, and its trips share a 300-minute limit. With a 60-second time limit the solver may return a
`FEASIBLE` plan that still uses only trucks and boats; give it more time to look for the drone split in Table 7.
