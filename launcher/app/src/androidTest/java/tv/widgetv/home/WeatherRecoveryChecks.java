package tv.widgetv.home;

import android.app.Instrumentation;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** Outage/recovery tests use isolated preferences and a fake transport; no user weather is replaced. */
public final class WeatherRecoveryChecks extends Instrumentation {
    private int checks;private boolean live;private Throwable failure;
    private void check(boolean v,String label){if(!v)throw new AssertionError(label);checks++;}
    private void ui(Runnable r){runOnMainSync(()->{try{r.run();}catch(Throwable e){failure=e;}});if(failure!=null)throw new AssertionError(failure);}
    @Override public void onCreate(Bundle args){super.onCreate(args);live=args!=null&&"true".equals(args.getString("live"));start();}
    private void fetch(Weather weather,boolean force)throws Exception{
        CountDownLatch done=new CountDownLatch(1);ui(()->weather.maybeFetch(force,done::countDown));
        if(!done.await(5,TimeUnit.SECONDS))throw new AssertionError("mock fetch completion timeout");
    }
    private static boolean pending(Weather w)throws Exception{
        java.lang.reflect.Field h=Weather.class.getDeclaredField("main"),r=Weather.class.getDeclaredField("retry");h.setAccessible(true);r.setAccessible(true);
        return ((Handler)h.get(w)).hasCallbacks((Runnable)r.get(w));
    }
    @Override public void onStart(){Bundle result=new Bundle();Weather[] weather={null};SharedPreferences primary=null,backup=null;
        try{
            long now=System.currentTimeMillis();JSONArray daily=daily(now);Weather.Forecast f=DailyWeatherFallback.parse(daily,"Shah Alam",now,now);
            check(f.dailyOnly&&f.hours.isEmpty(),"daily fallback never invents hourly data");
            check(f.days.size()==5&&f.days.get(0).min==24&&f.days.get(0).max==34,"official dates sorted and five daily ranges retained");
            check(f.periodCodes[0]==-1&&f.periodCodes[1]==95&&f.periodCodes[2]==61,"morning afternoon night outlook preserved");
            check(f.days.get(0).rainMax==-1&&!f.rainTimingAvailable&&f.sunrise==0,"missing probabilities rain timing and sunrise remain unknown");
            check(DailyWeatherFallback.code("Tiada hujan")==-1,"no rain does not become rainy or sunny");
            check(DailyWeatherFallback.code("Unknown new description")==-2,"unknown weather text is not a fabricated condition");
            Weather.Forecast fahrenheit=DailyWeatherFallback.parse(daily,"Shah Alam",now,now,true);
            check(fahrenheit.days.get(0).min==75&&fahrenheit.days.get(0).max==93,"fallback honours Fahrenheit configuration");
            boolean rejected=false;try{DailyWeatherFallback.parse(daily,"Other city",now,now);}catch(Exception e){rejected=true;}
            check(rejected,"wrong-city data rejected");
            rejected=false;try{DailyWeatherFallback.parse(daily,"Shah Alam",now+8*86400_000L,now);}catch(Exception e){rejected=true;}
            check(rejected,"outdated backup without today's forecast rejected");
            check(Weather.retryDelay(1)==30_000&&Weather.retryDelay(2)==60_000&&Weather.retryDelay(3)==120_000&&Weather.retryDelay(20)==300_000,"bounded recovery backoff");
            String suffix=String.valueOf(System.nanoTime());primary=getTargetContext().getSharedPreferences("weather_test_"+suffix,0);
            backup=getTargetContext().getSharedPreferences("weather_backup_test_"+suffix,0);
            AtomicBoolean up=new AtomicBoolean(false),corrupt=new AtomicBoolean(false);AtomicInteger requests=new AtomicInteger(),backups=new AtomicInteger();
            String full=new JSONArray().put(primary(now)).put(primary(now)).toString();
            SharedPreferences p=primary,b=backup;
            ui(()->{weather[0]=new Weather(getTargetContext(),p,b,(url,limit)->{
                requests.incrementAndGet();if(url.contains("data.gov.my")){backups.incrementAndGet();return daily.toString();}
                if(!up.get())throw new java.net.SocketTimeoutException("simulated primary timeout");
                return corrupt.get()?"{broken":full;
            },false);weather[0].setRunning(true);});
            fetch(weather[0],false);
            ui(()->{
                check(weather[0].lastFetchFailed(),"primary outage retained in state");
                check(weather[0].current()==null,"daily outlook is not exposed as current weather");
                check(weather[0].forecast()!=null&&weather[0].forecast().dailyOnly,"cold-start outage displays official daily fallback");
                try{check(pending(weather[0]),"failed request schedules automatic recovery");}catch(Exception e){throw new AssertionError(e);}
            });
            int before=requests.get();ui(()->weather[0].maybeFetch(false,()->{}));Thread.sleep(100);
            check(requests.get()==before,"minute calls cannot bypass retry backoff");
            up.set(true);fetch(weather[0],true);
            String original=primary.getString("forecast","");long originalAt=primary.getLong("at",0);
            ui(()->{
                check(!weather[0].lastFetchFailed()&&weather[0].current()!=null,"recovered primary restores current readings");
                check(!weather[0].forecast().dailyOnly&&weather[0].forecast().hours.size()==8,"recovered primary restores hourly forecast");
            });
            corrupt.set(true);fetch(weather[0],true);
            check(primary.getString("forecast","").equals(original)&&primary.getLong("at",0)==originalAt,"malformed response cannot erase last good primary cache");
            check(backups.get()==1,"retries reuse persisted daily data without hammering backup");
            ui(()->check(weather[0].forecast().saved&&!weather[0].forecast().dailyOnly,"recent saved hourly forecast explicitly labelled"));
            primary.edit().putLong("at",now-4*3600_000L).commit();
            ui(()->{
                check(weather[0].current()==null,"old observations hidden from Home header");
                check(weather[0].forecast().dailyOnly,"fresh daily outlook replaces expired primary observations");
            });
            backup.edit().clear().commit();
            ui(()->check(weather[0].forecast()!=null&&weather[0].forecast().saved,"saved forecast retained during complete provider outage"));
            primary.edit().putLong("at",now-25*3600_000L).commit();
            ui(()->{
                check(weather[0].forecast()==null,"24-hour expiry prevents indefinitely stale forecast display");
                weather[0].setRunning(false);
                try{check(!pending(weather[0]),"leaving launcher cancels recovery timer");}catch(Exception e){throw new AssertionError(e);}
            });
            ui(()->{
                ForecastView v=new ForecastView(getTargetContext(),null);v.layout(0,0,1696,620);
                v.setWeather(null,f,true);android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(1696,620,android.graphics.Bitmap.Config.ARGB_8888);
                v.draw(new android.graphics.Canvas(image));image.recycle();check(true,"daily-only forecast renders without current or hourly data");
                weather[0].shutdown();
            });
            before=requests.get();ui(()->weather[0].maybeFetch(true,()->{}));check(requests.get()==before,"shutdown prevents new requests");
            if(live){
                JSONArray actual=new JSONArray(Weather.download("https://api.data.gov.my/weather/forecast?contains=Shah%20Alam@location__location_name&limit=10",256*1024));
                Weather.Forecast actualForecast=DailyWeatherFallback.parse(actual,"Shah Alam",System.currentTimeMillis(),System.currentTimeMillis());
                check(actualForecast.days.size()==5,"real MET Malaysia feed provides current five-day backup on TV");
                result.putString("provider","MET Malaysia: "+actualForecast.days.size()+" days");
            }
            result.putString("stream",checks+" checks passed. Simulated outages/recovery"+(live?" plus real MET Malaysia read.":"."));finish(-1,result);
        }catch(Throwable e){result.putString("stream","FAIL after "+checks+" checks: "+e);finish(1,result);}
        finally{if(weather[0]!=null)ui(()->weather[0].shutdown());if(primary!=null)primary.edit().clear().commit();if(backup!=null)backup.edit().clear().commit();}
    }
    private static JSONArray daily(long now)throws Exception{
        JSONArray a=new JSONArray();LocalDate date=java.time.Instant.ofEpochMilli(now).atZone(JakimProvider.MALAYSIA).toLocalDate();
        for(int i=6;i>=0;i--)a.put(new JSONObject().put("location",new JSONObject().put("location_name","Shah Alam"))
                .put("date",date.plusDays(i).toString()).put("min_temp",24).put("max_temp",34).put("summary_forecast","Ribut petir")
                .put("morning_forecast","Tiada hujan").put("afternoon_forecast","Ribut petir").put("night_forecast","Hujan"));return a;
    }
    private static JSONObject primary(long now)throws Exception{
        JSONObject root=new JSONObject(),hourly=new JSONObject(),days=new JSONObject();
        String[] keys={"time","temperature_2m","weather_code","precipitation_probability","precipitation","is_day"};
        for(String key:keys)hourly.put(key,new JSONArray());
        long first=now/3600_000*3600-6*3600;
        for(int i=0;i<168;i++){
            hourly.getJSONArray("time").put(first+i*3600);hourly.getJSONArray("temperature_2m").put(25);
            hourly.getJSONArray("weather_code").put(3);hourly.getJSONArray("precipitation_probability").put(20);
            hourly.getJSONArray("precipitation").put(0);hourly.getJSONArray("is_day").put(1);
        }
        for(String key:new String[]{"time","temperature_2m_min","temperature_2m_max","weather_code","precipitation_probability_max","sunrise","sunset"})days.put(key,new JSONArray());
        LocalDate today=java.time.Instant.ofEpochMilli(now).atZone(JakimProvider.MALAYSIA).toLocalDate();
        for(int i=0;i<6;i++){
            long midnight=today.plusDays(i).atStartOfDay(JakimProvider.MALAYSIA).toEpochSecond();
            days.getJSONArray("time").put(midnight);days.getJSONArray("temperature_2m_min").put(24);days.getJSONArray("temperature_2m_max").put(32);
            days.getJSONArray("weather_code").put(3);days.getJSONArray("precipitation_probability_max").put(20);
            days.getJSONArray("sunrise").put(midnight+7*3600);days.getJSONArray("sunset").put(midnight+19*3600);
        }
        root.put("current",new JSONObject().put("temperature_2m",25).put("weather_code",3).put("is_day",1).put("apparent_temperature",27).put("relative_humidity_2m",80).put("wind_speed_10m",5));
        return root.put("hourly",hourly).put("daily",days);
    }
}
