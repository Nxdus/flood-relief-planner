# Test the API with mock data

With the Docker Compose database and Spring Boot running, open a separate PowerShell window. The demo contains fictional data for three communities, one depot, and one drone launch point. It supplies its own distances and coordinates.

```powershell
$api = 'http://localhost:8080/api'
Invoke-RestMethod 'http://localhost:8080/actuator/health'
Invoke-RestMethod "$api/sample-data"
Invoke-RestMethod "$api/sample-data/api-demo" -Method Post -ContentType 'application/json' -Body '{}'
```

The last request loads the demo into an empty database. A `409 CONFLICT` means planning data is already present. Use a separate test database if you want to keep your current data. The `replace` option in the [API contract](api.md#sample-data) clears existing planning data and runs before loading the demo.

## Solve the mixed flood scenario

```powershell
$scenarios = Invoke-RestMethod "$api/scenarios"
$mixed = $scenarios | Where-Object name -eq 'Demo mixed flood'
Invoke-RestMethod "$api/scenarios/$($mixed.id)/communities"
Invoke-RestMethod "$api/scenarios/$($mixed.id)/demand?alpha=0.5"

$request = @{ scenarioId = $mixed.id; alpha = 0.5; solver = 'MILP'; maxTrips = 12 }
$run = Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body ($request | ConvertTo-Json)
$deadline = (Get-Date).AddSeconds(30)
do {
    $result = Invoke-RestMethod "$api/runs/$($run.id)"
    if ($result.status -notin 'QUEUED', 'RUNNING') { break }
    Start-Sleep -Milliseconds 500
} while ((Get-Date) -lt $deadline)
$result | ConvertTo-Json -Depth 8
Invoke-RestMethod "$api/runs/$($run.id)/geojson" | ConvertTo-Json -Depth 12
```

At α = 0.5, expect **23 kits across four trips**, with one truck trip and three boat trips. The exact solver returns `OPTIMAL`. Change `$request.solver` to `GREEDY` and submit again to get a `FEASIBLE` plan. GeoJSON includes four route lines.

## Check the blocked crossing

```powershell
$blocked = $scenarios | Where-Object name -eq 'Demo blocked crossing'
$request.scenarioId = $blocked.id
Invoke-RestMethod "$api/runs" -Method Post -ContentType 'application/json' -Body ($request | ConvertTo-Json)
```

Expect HTTP `422 MODEL_INFEASIBLE` naming Canal district. Add `$request.modes = @('DRONE')` and submit again to test the drone launch point on the same scenario. Expect 11 drone trips, one kit per trip.
