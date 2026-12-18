package tv.widgetv.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Current weather and today's high/low from Open-Meteo, with a local RainViewer rain check.
 * One Open-Meteo request covers the prayer city and, when enabled, the second city.
 * MainActivity calls maybeFetch() only while it is resumed (onResume and the minute tick, whose receiver
 * is registered only while resumed). Bounded recovery retries stop when the activity pauses.
 * A MET Malaysia daily fallback keeps the forecast page useful during a primary-provider outage.
 * The last result is cached in SharedPreferences together with the URL it came from, so editing the
 * cities or units in config.xml never shows the old cities' numbers.
 */
final class Weather {
    interface Transport {String get(String url,int limit)throws Exception;}
    private static final String TAG = Config.TAG;
    private static final long STALE_MS = 10 * 60_000L, HIDE_MS = 3 * 60 * 60_000L, RETRY_GAP_MS = 10 * 60_000L;
    private static final long SAVED_MS=24*60*60_000L;

    /** One city's reading, in the configured units. */
    static final class City {
        final int temp, code;
        final int apparentTemp, humidity, windSpeed;
        final boolean day, radarRain;
        /** Today's high/low in that city's own local day. */
        final int max, min;
        final boolean hasRange;

        City(int temp, int code, boolean day, int max, int min, boolean hasRange) {
            this(temp, code, day, max, min, hasRange, -1, -1, -1);
        }

        City(int temp, int code, boolean day, int max, int min, boolean hasRange,
                int apparentTemp, int humidity, int windSpeed) {
            this(temp, code, day, max, min, hasRange, apparentTemp, humidity, windSpeed, false);
        }

        private City(int temp, int code, boolean day, int max, int min, boolean hasRange,
                int apparentTemp, int humidity, int windSpeed, boolean radarRain) {
            this.temp = temp;
            this.radarRain = radarRain;
            this.code = code;
            this.day = day;
            this.max = max;
            this.min = min;
            this.hasRange = hasRange;
            this.apparentTemp = apparentTemp;
            this.humidity = humidity;
            this.windSpeed = windSpeed;
        }
    }

    static final class Hour {
        final long at;
        final int temp, code, rain, humidity, apparentTemp, windSpeed;
        double precipitation = Double.NaN;
        final boolean day;
        Hour(long at, int temp, int code, int rain, boolean day, int humidity, int apparentTemp, int windSpeed) {
            this.at = at; this.temp = temp; this.code = code; this.rain = rain; this.day = day;
            this.humidity = humidity;
            this.apparentTemp = apparentTemp; this.windSpeed = windSpeed;
        }
    }
    static final class Day {
        final long at;
        final int min, max, code, rainMax;
        Day(long at, int min, int max, int code, int rainMax) {
            this.at = at; this.min = min; this.max = max; this.code = code; this.rainMax = rainMax;
        }
    }
    static final class Forecast {
        final List<Hour> hours = new ArrayList<>();
        final List<Day> days = new ArrayList<>();
        long updated, sunrise, sunset, nextRain;
        boolean rainTimingAvailable;
        String source="Open-Meteo";
        boolean dailyOnly,saved;
        int[] periodCodes;
    }

    private final SharedPreferences prefs;
    private final SharedPreferences fallbackPrefs;
    private final Transport transport;
    private final boolean radarEnabled;
    private final String cityLabel, fallbackUrl;
    private final boolean fahrenheit;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final boolean enabled;
    /** 1 (prayer city) or 2 (plus the second clock's city). */
    private final int cities;
    private final String url;
    private final String radarLatitude, radarLongitude;
    private long radarRainAt, lastRadarAttempt = -RETRY_GAP_MS;
    private boolean radarInFlight;
    private boolean inFlight;
    private boolean failed;
    private boolean running,closed;
    private int failures;
    private long nextAttempt, fallbackDue;
    private Runnable onChanged=()->{};
    private final Runnable retry=()->maybeFetch(false,onChanged);

    Weather(Context c) {
        this(c,c.getSharedPreferences("weather",Context.MODE_PRIVATE),c.getSharedPreferences("weather_daily_fallback",Context.MODE_PRIVATE),Weather::download,true);
    }
    Weather(Context c,SharedPreferences primary,SharedPreferences fallback,Transport transport,boolean radarEnabled){
        prefs=primary;fallbackPrefs=fallback;this.transport=transport;this.radarEnabled=radarEnabled;
        Config cfg = Config.get(c);
        cityLabel=cfg.cityLabel;
        fahrenheit="fahrenheit".equals(cfg.weatherUnits);
        fallbackUrl="https://api.data.gov.my/weather/forecast?contains="+android.net.Uri.encode(cityLabel)
                +"@location__location_name&limit=10";
        enabled = cfg.weatherEnabled;
        cities = cfg.secondEnabled ? 2 : 1;
        radarLatitude = coord(cfg.lat);
        radarLongitude = coord(cfg.lng);
        String lats = radarLatitude + (cities == 2 ? "," + coord(cfg.secondLat) : "");
        String lngs = radarLongitude + (cities == 2 ? "," + coord(cfg.secondLng) : "");
        url = "https://api.open-meteo.com/v1/forecast?latitude=" + lats + "&longitude=" + lngs
                + "&current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m"
                + "&hourly=temperature_2m,weather_code,precipitation_probability,precipitation,is_day,relative_humidity_2m,apparent_temperature,wind_speed_10m"
                + "&daily=temperature_2m_max,temperature_2m_min,weather_code,precipitation_probability_max,sunrise,sunset&timezone=auto&forecast_days=6&timeformat=unixtime&wind_speed_unit=kmh"
                + "&temperature_unit=" + cfg.weatherUnits;
    }

    private static String coord(double v) {
        return String.format(Locale.US, "%.4f", v);
    }

    /**
     * Index 0 the prayer city, 1 the second city (when enabled). null when weather is off, never
     * fetched for the current config, or older than 3 hours (hidden).
     */
    City[] current() {
        return readCities(HIDE_MS);
    }

    /** Saved temperatures are restricted to the labelled forecast page, never Home's live header. */
    City[] forecastCities(){return readCities(SAVED_MS);}

    private City[] readCities(long maxAge) {
        if (!enabled || !url.equals(prefs.getString("url", ""))) return null;
        long at = prefs.getLong("at", 0);
        if (at == 0 || System.currentTimeMillis() < at || System.currentTimeMillis() - at > maxAge) return null;
        City[] out = new City[cities];
        for (int i = 0; i < cities; i++) {
            out[i] = new City(prefs.getInt("t" + i, 0), prefs.getInt("c" + i, 0), prefs.getBoolean("d" + i, true),
                    prefs.getInt("x" + i, 0), prefs.getInt("n" + i, 0), prefs.contains("x" + i),
                    prefs.getInt("a" + i, -1), prefs.getInt("h" + i, -1), prefs.getInt("w" + i, -1));
        }
        out[0] = applyRadarRain(out[0], radarRainAt, System.currentTimeMillis());
        return out;
    }

    static City applyRadarRain(City city, long frameTime, long now) {
        boolean canSupplement = (city.code >= 0 && city.code <= 3) || city.code == 45
                || city.code == 48 || city.code == 51 || city.code == 53 || city.code == 55;
        if (!canSupplement || !LocalRainRadar.isFresh(frameTime, now)) return city;
        return new City(city.temp, 61, city.day, city.max, city.min, city.hasRange,
                city.apparentTemp, city.humidity, city.windSpeed, true);
    }

    boolean lastFetchFailed() { return failed; }

    Forecast forecast() {
        if(!enabled)return null;
        long now=System.currentTimeMillis(),at=prefs.getLong("at",0);Forecast saved=null;
        if(readCities(SAVED_MS)!=null)try{
            saved=parseForecast(new JSONObject(prefs.getString("forecast","")),now,at);
            saved.saved=failed||now-at>=STALE_MS;
            if(now-at<=HIDE_MS)return saved;
        }catch(Exception ignored){}
        long fallbackAt=fallbackPrefs.getLong("at",0);
        if(fallbackUrl.equals(fallbackPrefs.getString("url",""))&&fallbackAt>0&&now>=fallbackAt&&now-fallbackAt<=SAVED_MS)try{
            return DailyWeatherFallback.parse(new JSONArray(fallbackPrefs.getString("json","")),cityLabel,now,fallbackAt,fahrenheit);
        }catch(Exception ignored){}
        return saved;
    }

    static long retryDelay(int failures){return failures<=1?30_000:failures==2?60_000:failures==3?120_000:300_000;}
    void setRunning(boolean value){running=value;main.removeCallbacks(retry);}
    void networkAvailable(){if(!closed&&running&&!inFlight){nextAttempt=0;maybeFetch(false,onChanged);}}

    static Forecast parseForecast(JSONObject json, long now, long updated) throws Exception {
        Forecast out = new Forecast();
        out.updated = updated;
        JSONObject hourly = json.getJSONObject("hourly"), daily = json.getJSONObject("daily");
        JSONArray ht = hourly.getJSONArray("time"), dt = daily.getJSONArray("time");
        JSONArray amounts = hourly.optJSONArray("precipitation");
        boolean complete = true;
        int timingHours = 0;
        for (int i = 0; i < ht.length(); i++) {
            long at = ht.getLong(i) * 1000L;
            if (at <= now || at > now + 24 * 60 * 60_000L) continue;
            timingHours++;
            double amount = amounts == null ? Double.NaN : amounts.optDouble(i, Double.NaN);
            if (!Double.isFinite(amount) || amount < 0) { complete = false; continue; }
            int code = hourly.getJSONArray("weather_code").getInt(i);
            if (out.nextRain == 0 && amount > 0 && WeatherAtmosphereView.rainCode(code)) out.nextRain = at;
        }
        out.rainTimingAvailable = complete && timingHours == 24;
        for (int i = 0; i < ht.length() && out.hours.size() < 8; i++) {
            long at = ht.getLong(i) * 1000L;
            if (at < now) continue;
            int rain = hourly.getJSONArray("precipitation_probability").getInt(i);
            if (rain < 0 || rain > 100) throw new IllegalArgumentException("Invalid rain probability");
            out.hours.add(new Hour(at, (int) Math.round(hourly.getJSONArray("temperature_2m").getDouble(i)),
                    hourly.getJSONArray("weather_code").getInt(i), rain, hourly.getJSONArray("is_day").getInt(i) == 1,
                    optionalPercent(hourly, "relative_humidity_2m", i),
                    optionalRounded(hourly, "apparent_temperature", i), optionalRounded(hourly, "wind_speed_10m", i)));
            double amount = amounts == null ? Double.NaN : amounts.optDouble(i, Double.NaN);
            out.hours.get(out.hours.size()-1).precipitation = Double.isFinite(amount) && amount >= 0 ? amount : Double.NaN;
        }
        java.time.LocalDate today = java.time.Instant.ofEpochMilli(now).atZone(JakimProvider.MALAYSIA).toLocalDate();
        for (int i = 0; i < dt.length() && out.days.size() < 5; i++) {
            long at = dt.getLong(i) * 1000L;
            if (java.time.Instant.ofEpochMilli(at).atZone(JakimProvider.MALAYSIA).toLocalDate().isBefore(today)) continue;
            if (java.time.Instant.ofEpochMilli(at).atZone(JakimProvider.MALAYSIA).toLocalDate().equals(today)) {
                JSONArray rise = daily.optJSONArray("sunrise"), set = daily.optJSONArray("sunset");
                out.sunrise = rise == null ? 0 : Math.max(0, rise.optLong(i, 0)) * 1000L;
                out.sunset = set == null ? 0 : Math.max(0, set.optLong(i, 0)) * 1000L;
            }
            int min = (int) Math.round(daily.getJSONArray("temperature_2m_min").getDouble(i));
            int max = (int) Math.round(daily.getJSONArray("temperature_2m_max").getDouble(i));
            if (max < min) throw new IllegalArgumentException("Invalid temperature range");
            out.days.add(new Day(at, min, max, daily.getJSONArray("weather_code").getInt(i),
                    optionalPercent(daily, "precipitation_probability_max", i)));
        }
        if (out.hours.isEmpty() || out.days.isEmpty()) throw new IllegalArgumentException("No current forecast");
        return out;
    }

    private static int optionalPercent(JSONObject object, String key, int index) {
        JSONArray values = object.optJSONArray(key);
        if (values == null || values.isNull(index)) return -1;
        int value = values.optInt(index, -1);
        return value >= 0 && value <= 100 ? value : -1;
    }

    private static int optionalRounded(JSONObject object, String key, int index) {
        JSONArray values = object.optJSONArray(key);
        double value = values == null ? Double.NaN : values.optDouble(index, Double.NaN);
        return Double.isFinite(value) ? (int) Math.round(value) : Integer.MIN_VALUE;
    }

    /** Refresh every ten minutes; failures retry after 30s, 60s, 120s, then at most every five minutes. */
    void maybeFetch(boolean force, Runnable onDone) {
        if (!enabled||closed) return;
        onChanged=onDone;
        long now = System.currentTimeMillis();
        long elapsedNow=SystemClock.elapsedRealtime();
        boolean stale = !url.equals(prefs.getString("url", "")) || now - prefs.getLong("at", 0) >= STALE_MS;
        if (!inFlight && (force || (stale && elapsedNow>=nextAttempt))) {
            inFlight = true;
            Log.i(TAG, "weather: fetch start" + (force ? " (forced)" : ""));
            net.execute(() -> {
                boolean ok = fetch();
                if(!ok)fetchDailyFallback();
                main.post(() -> {
                    if(closed)return;
                    inFlight = false;
                    failed = !ok;
                    failures=ok?0:failures+1;
                    long delay=ok?STALE_MS:retryDelay(failures);
                    nextAttempt=SystemClock.elapsedRealtime()+delay;
                    Log.i(TAG,"weather: next attempt in "+delay/1000+"s");
                    main.removeCallbacks(retry);if(running)main.postDelayed(retry,delay);
                    onDone.run();
                });
            });
        }

        long elapsed = SystemClock.elapsedRealtime();
        if (!radarEnabled || radarInFlight || elapsed - lastRadarAttempt < RETRY_GAP_MS) return;
        radarInFlight = true;
        lastRadarAttempt = elapsed;
        net.execute(() -> {
            long frame = LocalRainRadar.fetch(radarLatitude, radarLongitude);
            Log.i(TAG, frame == 0 ? "weather radar: no fresh rain signal" : "weather radar: rain nearby");
            main.post(() -> {
                if(closed)return;
                radarInFlight = false;
                if (radarRainAt != frame) {
                    radarRainAt = frame;
                    onDone.run();
                }
            });
        });
    }

    private void fetchDailyFallback(){
        long now=System.currentTimeMillis();
        // This feed updates daily. Reuse it across retries and restarts rather than hammering it.
        long at=fallbackPrefs.getLong("at",0);
        if(fallbackUrl.equals(fallbackPrefs.getString("url",""))&&now>=at&&now-at<30*60_000L)return;
        if(now<fallbackDue)return;
        fallbackDue=now+5*60_000L;
        try{
            JSONArray rows=new JSONArray(transport.get(fallbackUrl,256*1024));
            DailyWeatherFallback.parse(rows,cityLabel,now,now,fahrenheit);
            fallbackPrefs.edit().putString("url",fallbackUrl).putString("json",rows.toString()).putLong("at",now).apply();
            Log.i(TAG,"weather: MET Malaysia daily fallback ready");
        }catch(Exception e){Log.w(TAG,"weather: daily fallback unavailable: "+e.getClass().getSimpleName());}
    }

    static String download(String url,int limit)throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        try{
            conn.setConnectTimeout(12_000);conn.setReadTimeout(12_000);conn.setUseCaches(false);
            conn.setRequestProperty("Accept","application/json");
            conn.setRequestProperty("User-Agent","Octahedron/3.1 (https://github.com/whothef-git/sony-tv)");
            int status=conn.getResponseCode();if(status!=200)throw new java.io.IOException("HTTP "+status);
            try(InputStream in=conn.getInputStream();ByteArrayOutputStream body=new ByteArrayOutputStream()){
                byte[] b=new byte[8192];int n;
                while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new java.io.IOException("Cancelled");
                    if(body.size()+n>limit)throw new java.io.IOException("Response too large");body.write(b,0,n);}
                return body.toString("UTF-8");
            }
        }finally{conn.disconnect();}
    }

    private boolean fetch() {
        try {
            // Open-Meteo answers one location with an object and several with an array.
            String json = transport.get(url,2*1024*1024).trim();
            JSONArray arr = json.startsWith("[") ? new JSONArray(json) : new JSONArray().put(new JSONObject(json));
            parseForecast(arr.getJSONObject(0), System.currentTimeMillis(), System.currentTimeMillis());
            SharedPreferences.Editor e = prefs.edit().clear();
            StringBuilder log = new StringBuilder("weather: fetch ok");
            for (int i = 0; i < cities; i++) {
                JSONObject cur = arr.getJSONObject(i).getJSONObject("current");
                double t = cur.getDouble("temperature_2m");
                int code = cur.getInt("weather_code");
                boolean day = cur.getInt("is_day") == 1;
                int apparent = (int) Math.round(cur.getDouble("apparent_temperature"));
                int humidity = cur.getInt("relative_humidity_2m");
                int wind = (int) Math.round(cur.getDouble("wind_speed_10m"));
                if (humidity < 0 || humidity > 100 || wind < 0) throw new IllegalArgumentException("Invalid weather metrics");
                JSONObject daily = arr.getJSONObject(i).getJSONObject("daily");
                double max = daily.getJSONArray("temperature_2m_max").getDouble(0);
                double min = daily.getJSONArray("temperature_2m_min").getDouble(0);
                e.putInt("t" + i, (int) Math.round(t)).putInt("c" + i, code).putBoolean("d" + i, day)
                        .putInt("x" + i, (int) Math.round(max)).putInt("n" + i, (int) Math.round(min))
                        .putInt("a" + i, apparent).putInt("h" + i, humidity).putInt("w" + i, wind);
                log.append(i == 0 ? " here=" : " second=").append(t).append(" code=").append(code)
                        .append(" is_day=").append(day ? 1 : 0).append(" max=").append(max).append(" min=").append(min);
            }
            e.putString("forecast", arr.getJSONObject(0).toString());
            e.putString("url", url).putLong("at", System.currentTimeMillis()).apply();
            Log.i(TAG, log.toString());
            return true;
        } catch (Exception ex) {
            Log.w(TAG, "weather: fetch failed: " + ex);
            return false;
        }
    }

    /** WMO weather code to one of the seven thin-line icons. */
    static int icon(City c) {
        int w = c.code;
        if (w == 0) return c.day ? R.drawable.wx_clear_day : R.drawable.wx_clear_night;
        if (w == 1 || w == 2) return c.day ? R.drawable.wx_partly_day : R.drawable.wx_partly_night;
        if (w == 3) return R.drawable.wx_cloudy;
        if (w == 45 || w == 48) return R.drawable.wx_fog;
        if ((w >= 71 && w <= 77) || w == 85 || w == 86) return R.drawable.wx_snow;
        if (w >= 95) return R.drawable.wx_thunder;
        if ((w >= 51 && w <= 67) || (w >= 80 && w <= 82)) return R.drawable.wx_rain;
        return R.drawable.wx_cloudy;
    }

    void shutdown() {
        closed=true;running=false;main.removeCallbacksAndMessages(null);onChanged=()->{};
        net.shutdownNow();
    }
}
