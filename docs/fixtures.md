# Fixtures

Fixtures is the fifth screen, immediately after Smart Home. It owns the area below the existing header and hides the application dock/grid while selected. The existing clock, wallpaper, weather and other screens retain their bounds.

- Premier League: matches beside the complete 20-team standings, in two compact columns.
- UEFA Champions League: the same layout, with all available league-phase teams accessible across 18-team table pages.
- Team abbreviations come from the provider (for example ARS). Kickoffs and dates use Malaysia time.
- Matches are grouped by **EPL gameweek** or **Champions League matchday**, then Malaysia date and kickoff time. Each row shows time first, then LIVE/FT or other status. The window covers seven days ago to fourteen days ahead. Scheduled games never display an invented 0–0 score. Group headings repeat when continuing on another page.

## TV remote

From the Fixtures tab, press Down to enter matches. Left/Right moves between matches and standings; Right inside the first standings column reaches the second column. Up/Down browses rows and automatically pages matches/standings. After the last row, Down reaches the league footer. Down or OK on the EPL footer opens Champions League. OK or Left on the Champions League footer returns to EPL. Up from a first row and Back return to the tab; Back again returns Home. All 36 Champions League table rows are reachable.

## Data and refresh

The isolated read-only client uses the public ESPN JSON endpoints on `site.api.espn.com`, with league identifiers `eng.1` and `uefa.champions`:

- `/apis/site/v2/sports/soccer/{league}/scoreboard?limit=200&dates={yyyyMM}` (calendar months covering the bounded match window)
- `/apis/v2/sports/soccer/{league}/standings`

These endpoints are undocumented, have no guaranteed availability or refresh delay, and may change. No API key, external backend, team-logo downloads or new libraries are used. The UI displays the provider's standings without applying speculative points changes, which could double-count an already updated match. “Updated” is the successful retrieval time, not a guarantee of instantaneous match reporting.

ESPN does not provide round numbers in its scoreboard. Round assignments are enriched from the Premier League's public FPL `bootstrap-static` teams and `fixtures` APIs, and UEFA's public `match.uefa.com/v5/matches` API, filtered to the match window. Opponents and kickoff times must match; numbers are never calculated from calendar weeks. Explicit name equivalences handle provider naming differences, without relying on ambiguous abbreviations. Ambiguous, unavailable or unassigned round metadata shows **Round unavailable** while scores remain usable. Metadata refreshes every 15 minutes (one-minute retry on failure) and is retained in memory for up to six hours. Public competition endpoints can also change.

While this screen is visible and the launcher is resumed, live scores refresh every minute, other scores every five minutes and standings every two minutes. Requests run on one dedicated worker with timeouts and a 2 MiB response limit. Leaving the screen stops future polling; an in-flight bounded read may finish. The two leagues retain their latest successful data in memory. Failures retain that data with a Cached label; old successful responses show Stale. A cold-start failure shows unavailable/loading states rather than sample scores.

## Verification

`FixturesChecks` is an Android instrumentation runner covering provider parsing, live/pre-game/final status, abbreviations, duplicates, date parsing, full standings, remote table traversal and league switching with an injected mock transport. Passing `-e live true` adds separate read-only checks against the real ESPN feeds. It does not verify a live game's reporting delay or alter any smart-home device.

The design preview's fictional scores and standings are not included in production source.

### TV checks — 15 December 2026

- `FixturesChecks -e live true`: **42 checks passed** on Sony BRAVIA Android 10: 36 deterministic mock checks and six real-provider checks. These include Malaysia-date rollover, round/date grouping, heading-aware pagination, ambiguous/missing rounds and provider team-name differences.
- Actual TV requests returned EPL **20 teams / 30 matches** and Champions League **36 teams / 18 matches** in the selected date window.
- All **30 EPL fixtures** matched official FPL gameweek assignments; all **18 Champions League fixtures** matched UEFA matchday assignments. The gameweek/matchday layouts were rendered offscreen on the TV and inspected.
- The provider rejected soccer date ranges with HTTP 400; calendar-month requests were verified and adopted instead.
- Mock remote traversal reached EPL position 20 and Champions League position 36, including the second table page. This verifies navigation logic and drawing; full on-screen visual review is separate.
- No AC, Tapo or Kasa commands were sent. The TV was playing a video, so the background tests did not open the launcher for visual review.
- The actual Android Fixtures view was rendered offscreen on the TV with real provider data. EPL's complete 20-team table and the Champions League page ending at position 36 were visually inspected for fit. Full launcher-screen visual review remains separate.

Feed retrieval/parsing does not verify reporting delay against a match actually in progress.
