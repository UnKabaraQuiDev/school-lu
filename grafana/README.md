Backend errors and logs are available in **School LU - Errors & Logs**, linked
from the main dashboard. The dashboard initially shows ERROR and WARN entries;
use the Log level selector to include other messages. Exceptions display their
stack traces, including causes. Expand an entry to inspect its fields.

In Grafana Explore, select **Loki** and query:

```logql
{service_name="school-lu", level="ERROR"} | json
```

The app writes rotating Logstash JSON files to the `app_logs` volume. Alloy
tails the active file and forwards entries to Loki. Each exception is one JSON
entry, so its stack trace stays together. Loki retains logs for 14 days; local
file archives are limited to 7 days and 100 MB. Alloy read offsets and Loki data
persist across container restarts. Collection begins with this deployment;
existing console logs are not imported.

Run the normal backend deployment and restart workflows to activate the setup.
The restart workflow starts Loki and Alloy and recreates Grafana to load its
provisioned datasource and dashboards. For local Compose deployments, rebuild
the app and start all services with `docker compose up -d --build`, using the
existing environment variables. No additional credentials or published ports
are needed for Loki or Alloy.
