# Weather outage recovery

Successful Open-Meteo requests retain the normal ten-minute refresh interval. Failed requests retry after 30 seconds, 60 seconds, two minutes, then five minutes. Retries stop while the launcher is paused and after destruction; a newly validated network triggers another eligible fetch. Requests remain off the main thread, have connection/read timeouts, and responses are bounded in size. A malformed response does not erase the last successful forecast.

The current-temperature header retains its existing three-hour freshness limit. A still-usable saved forecast can remain on the Weather page for up to 24 hours, with **SAVED / Saved forecast** labels. Future-dated caches and forecasts without remaining hours/days are rejected.

When Open-Meteo fails, the launcher can fetch the official **MET Malaysia** daily forecast via [data.gov.my](https://developer.data.gov.my/realtime-api/weather). This feed is licensed [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). Only entries matching the configured local city's name are accepted; for this installation that is Shah Alam. The source updates daily, so successful fallback results are reused for at least 30 minutes across retries and restarts. Failed fallback requests wait five minutes before another attempt.

The fallback provides five daily forecast ranges plus the published morning, afternoon and night outlook. It does **not** supply live temperature, hourly precipitation probabilities, sunrise/sunset or radar. Those readings are never invented: the page is labelled **DAILY OUTLOOK**, unavailable hourly content is identified, and missing metrics remain blank. Fallback forecasts do not activate Home's current-weather rain effects. Madinah current weather still requires a successful primary request.

The primary source resumes automatically after a successful request. No API keys, external server, device credentials or new libraries are required. No smart-home control commands are involved.

This improves recovery and keeps useful forecast content available. It cannot guarantee connectivity or delivery from either public provider.

## Validation — 18 December 2026

- `WeatherRecoveryChecks -e live true`: 28 checks passed on Sony BRAVIA Android 10, covering simulated primary timeouts, corrupt responses, cache preservation, freshness limits, fallback rendering, bounded retries, pause/shutdown cancellation and a real five-day MET Malaysia response. Tests used isolated preferences.
- Actual launcher: Open-Meteo timed out; the MET Malaysia daily fallback loaded successfully. The automatic primary retry then restored current conditions, eight hourly entries and the five-day outlook. The full Weather screen was captured and visually inspected on the TV.
- No smart-home commands were sent or credentials changed.
