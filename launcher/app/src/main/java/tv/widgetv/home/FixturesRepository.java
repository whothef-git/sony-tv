package tv.widgetv.home;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Public, undocumented ESPN read-only feeds. Polls only while Fixtures is visible and resumed. */
final class FixturesRepository {
    interface Transport { JSONObject get(String url) throws Exception; }
    private final Transport transport;
    private final FixtureRounds rounds=new FixtureRounds();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final FootballData.League[] data={FootballData.League.empty(),FootballData.League.empty()};
    private final long[] scoresDue={0,0},tableDue={0,0};
    private boolean active,busy,closed;
    private int league,generation;
    private Runnable listener=()->{};
    private final Runnable tick=this::refresh;
    FixturesRepository(){this(FixturesRepository::download);}
    FixturesRepository(Transport transport){this.transport=transport;}
    FootballData.League get(int index){return data[index];}
    void setListener(Runnable listener){this.listener=listener;}
    void setActive(boolean on,int selected){
        league=selected;active=on;
        main.removeCallbacks(tick);
        if(on&&!closed)refresh();
    }
    private void refresh(){
        if(closed||!active)return;
        if(busy){main.postDelayed(tick,1000);return;}
        final int index=league;long now=SystemClock.elapsedRealtime();
        final boolean scores=now>=scoresDue[index],table=now>=tableDue[index];
        if(!scores&&!table){main.postDelayed(tick,Math.max(1000,Math.min(scoresDue[index],tableDue[index])-now));return;}
        busy=true;final int token=generation;final FootballData.League old=data[index];
        io.execute(()->{
            List<FootballData.Match> matches=old.matches;List<FootballData.Standing> standings=old.table;
            long scoresAt=old.scoresAt,tableAt=old.tableAt;String scoreError=old.scoreError,tableError=old.tableError;
            if(scores)try{
                matches=readMatches(transport,index,LocalDate.now(ZoneOffset.UTC));
                matches=rounds.enrich(transport,index,matches,System.currentTimeMillis());
                scoresAt=System.currentTimeMillis();scoreError="";
            }catch(Exception e){scoreError="Scores unavailable";}
            if(table)try{
                standings=FootballData.standings(transport.get(tableUrl(index)));
                tableAt=System.currentTimeMillis();tableError="";
            }catch(Exception e){tableError="Table unavailable";}
            FootballData.League result=new FootballData.League(matches,standings,scoresAt,tableAt,scoreError,tableError);
            main.post(()->{
                if(closed||token!=generation)return;
                busy=false;data[index]=result;long finished=SystemClock.elapsedRealtime();
                // Back off on failures. A live game refreshes once a minute; other matches every five.
                if(scores)scoresDue[index]=finished+(!result.scoreError.isEmpty()||result.hasLive()?60_000:300_000);
                if(table)tableDue[index]=finished+120_000;
                listener.run();main.removeCallbacks(tick);if(active)refresh();
            });
        });
    }
    static String scoresUrl(int index,LocalDate date){
        return "https://site.api.espn.com/apis/site/v2/sports/soccer/"+FootballData.SLUGS[index]
                +"/scoreboard?limit=200&dates="+date.format(DateTimeFormatter.ofPattern("yyyyMM"));
    }
    static List<FootballData.Match> readMatches(Transport transport,int index,LocalDate date)throws Exception{
        // Soccer accepts calendar-month queries; a date-range query returns HTTP 400.
        LocalDate from=date.minusDays(7),to=date.plusDays(14);
        JSONArray all=new JSONArray();
        for(YearMonth month=YearMonth.from(from);!month.isAfter(YearMonth.from(to));month=month.plusMonths(1)){
            JSONArray events=transport.get(scoresUrl(index,month.atDay(1))).getJSONArray("events");
            for(int i=0;i<events.length();i++)all.put(events.get(i));
        }
        long start=from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        long end=to.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
        List<FootballData.Match> out=new ArrayList<>();
        for(FootballData.Match m:FootballData.matches(new JSONObject().put("events",all)))
            if(m.live||(m.kickoff>=start&&m.kickoff<end))out.add(m);
        return out;
    }
    static String tableUrl(int index){return "https://site.api.espn.com/apis/v2/sports/soccer/"+FootballData.SLUGS[index]+"/standings";}
    static JSONObject download(String url) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        c.setConnectTimeout(8000);c.setReadTimeout(8000);c.setUseCaches(false);
        c.setRequestProperty("Accept","application/json");
        c.setRequestProperty("User-Agent","Octahedron/3.1 (Android TV)");
        try {
            int status=c.getResponseCode();
            if(status!=200)throw new IOException("Football feed HTTP "+status);
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            try(InputStream in=c.getInputStream()){
                byte[] b=new byte[8192];int n;
                while((n=in.read(b))!=-1){if(Thread.currentThread().isInterrupted())throw new IOException("Cancelled");
                    if(bytes.size()+n>2*1024*1024)throw new IOException("Football response too large");bytes.write(b,0,n);}
            }
            String json=bytes.toString("UTF-8").trim();
            return json.startsWith("[")?new JSONObject().put("items",new JSONArray(json)):new JSONObject(json);
        }finally{c.disconnect();}
    }
    void shutdown(){closed=true;active=false;generation++;main.removeCallbacksAndMessages(null);listener=()->{};io.shutdownNow();}
}
