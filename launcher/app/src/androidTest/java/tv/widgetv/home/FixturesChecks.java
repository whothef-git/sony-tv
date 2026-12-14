package tv.widgetv.home;

import android.app.Instrumentation;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.List;

/** Deterministic parser/navigation checks. Optional live=true separately verifies public feed reads. */
public final class FixturesChecks extends Instrumentation {
    private int checks;
    private boolean live;
    private Throwable failure;
    private void check(boolean value,String name){if(!value)throw new AssertionError(name);checks++;}
    @Override public void onCreate(Bundle args){super.onCreate(args);live=args!=null&&"true".equals(args.getString("live"));start();}
    private void ui(Runnable r){runOnMainSync(()->{try{r.run();}catch(Throwable e){failure=e;}});if(failure!=null)throw new AssertionError(failure);}
    @Override public void onStart(){Bundle result=new Bundle();FixturesView[] view={null};
        try {
            JSONObject scores=scoreFixture();
            List<FootballData.Match> m=FootballData.matches(scores);
            check(m.size()==3,"valid matches retained and duplicates removed");
            FootballData.Match playing=m.stream().filter(x->x.live).findFirst().get();
            check(playing.status.equals("LIVE 67'"),"live status retained in date grouping");
            check(playing.home.equals("ARS")&&playing.away.equals("CHE"),"home/away independent of array order");
            check(playing.score.equals("2 – 1"),"live score parsed");
            check(playing.kickoff>0,"minute-precision ESPN timestamp supported");
            check(m.get(0).id.equals("done")&&m.get(1).id.equals("live")&&m.get(2).id.equals("pre"),"dates and kickoff times sorted chronologically");
            check(playing.day.equals(LocalDate.of(2026,12,16))&&playing.day.equals(m.get(2).day),"UTC midnight rollover grouped using Malaysia date");
            check(FixturesView.matchPageEnd(m,0,120,22)==2,"round/date headings reserve space before pagination");
            check(FixturesView.matchPageEnd(m,0,122,22)==3,"same-date matches share headings");
            check(FixturesView.matchPageEnd(m,1,82,22)==3,"continued round/date group fits both matches");
            List<FixtureRounds.Round> rounds=java.util.Arrays.asList(
                    new FixtureRounds.Round("ARS","CHE",m.get(0).kickoff,"epl-16","Gameweek 16",16),
                    new FixtureRounds.Round("ARS","CHE",playing.kickoff,"epl-17","Gameweek 17",17),
                    new FixtureRounds.Round("ARS","CHE",m.get(2).kickoff,"epl-17","Gameweek 17",17));
            // A matching time/pair with conflicting assignments must not get a guessed gameweek.
            check(FixtureRounds.apply(m,rounds).get(0).roundKey.equals("unknown"),"ambiguous round rejected");
            List<FootballData.Match> grouped=FixtureRounds.apply(m,java.util.Collections.singletonList(
                    new FixtureRounds.Round("ARS","CHE",playing.kickoff,"epl-17","Gameweek 17",17)));
            check(grouped.stream().allMatch(x->x.roundLabel.equals("Gameweek 17")),"provider round applied to matching opponents and kickoff");
            check(FixtureRounds.apply(m,java.util.Collections.emptyList()).get(0).roundLabel.equals("Round unavailable"),"metadata failure preserves scores without fabricated weeks");
            check(!FixtureRounds.identity("Bayern Munich").equals(FixtureRounds.identity("Manchester United")),"same ESPN abbreviation cannot conflate different teams");
            check(FixtureRounds.identity("Manchester City").equals(FixtureRounds.identity("Man City")),"official team-name equivalence");
            check(FixtureRounds.identity("Internazionale").equals(FixtureRounds.identity("Inter")),"Inter provider naming equivalence");
            check(FixtureRounds.identity("Bodø/Glimt").equals(FixtureRounds.identity("Bodo/Glimt")),"Norwegian team name equivalence");
            JSONObject teams=new JSONObject().put("teams",new JSONArray().put(new JSONObject().put("id",1).put("name","Arsenal")).put(new JSONObject().put("id",2).put("name","Chelsea")));
            JSONArray fpl=new JSONArray().put(new JSONObject().put("event",16).put("team_h",1).put("team_a",2).put("kickoff_time","2026-12-15T20:00:00Z"));
            check(FixtureRounds.epl(teams,fpl).get(0).label.equals("Gameweek 16"),"gameweek read from official FPL event");
            fpl.getJSONObject(0).put("event",JSONObject.NULL);
            check(FixtureRounds.epl(teams,fpl).isEmpty(),"unassigned FPL fixture has no fabricated gameweek");
            check(m.stream().filter(x->x.id.equals("pre")).findFirst().get().score.equals("—"),"upcoming zero is not a played score");
            check(m.stream().filter(x->x.id.equals("done")).findFirst().get().status.equals("FT"),"final result identified");
            check(FootballData.matches(new JSONObject().put("events",new JSONArray())).isEmpty(),"no matches is a valid empty state");
            boolean rejected=false;try{FootballData.matches(new JSONObject());}catch(Exception e){rejected=true;}
            check(rejected,"invalid feed is not a successful empty response");
            check(FootballData.standings(tableFixture(20)).size()==20,"complete EPL standings");
            check(FootballData.standings(tableFixture(36)).size()==36,"complete Champions League standings");
            check(FootballData.standings(tableFixture(20)).get(19).rank==20,"rank ordering preserved");
            check(FixturesRepository.scoresUrl(0,LocalDate.of(2026,12,15)).endsWith("dates=202612"),"supported calendar-month query");
            java.util.Set<String> months=new java.util.HashSet<>();
            FixturesRepository.readMatches(url->{months.add(url);return scoreFixture();},0,LocalDate.of(2027,1,2));
            check(months.size()==2&&months.stream().anyMatch(x->x.endsWith("dates=202612"))&&months.stream().anyMatch(x->x.endsWith("dates=202701")),"match window covers year/month boundary");
            check(ScreenTabs.LABELS.length==5&&ScreenTabs.LABELS[4].equals("Fixtures"),"fifth tab follows Smart Home");
            ui(()->{
                FixturesRepository repo=new FixturesRepository(url->url.contains("scoreboard")?scoreFixture():tableFixture(url.contains("eng.1")?20:36));
                view[0]=new FixturesView(getTargetContext(),null,repo);
                view[0].layout(0,0,1696,620);view[0].setScreenActive(true);view[0].setRunning(true);view[0].setCardsFocused(true);
            });
            waitForLoaded(view[0],"20 teams");
            ui(()->{
                FixturesView v=view[0];check(v.move(KeyEvent.KEYCODE_DPAD_UP),"up from first match returns to tabs");
                v.move(KeyEvent.KEYCODE_DPAD_RIGHT);
                for(int i=0;i<19;i++)v.move(KeyEvent.KEYCODE_DPAD_DOWN);
                check(v.selectedTableIndex()==19,"all 20 EPL teams remotely reachable");
                v.move(KeyEvent.KEYCODE_DPAD_DOWN);check(v.selectedPane()==2,"table end reaches league footer");
                v.select();check(v.selectedLeague()==1,"footer enters Champions League");
            });
            waitForLoaded(view[0],"36 teams");
            ui(()->{
                FixturesView v=view[0];v.move(KeyEvent.KEYCODE_DPAD_RIGHT);
                for(int i=0;i<35;i++)v.move(KeyEvent.KEYCODE_DPAD_DOWN);
                check(v.selectedTableIndex()==35,"all 36 UCL teams reachable across table pages");
                android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(1696,620,android.graphics.Bitmap.Config.ARGB_8888);
                v.draw(new android.graphics.Canvas(b));b.recycle();check(true,"last UCL page draws");
                v.move(KeyEvent.KEYCODE_DPAD_DOWN);v.select();check(v.selectedLeague()==0,"return to Premier League");
                v.setRunning(false);v.setScreenActive(false);
            });
            if(live){
                for(int i=0;i<2;i++){
                    List<FootballData.Standing> table=FootballData.standings(FixturesRepository.download(FixturesRepository.tableUrl(i)));
                    check(!table.isEmpty(),"live provider standings parsed for "+FootballData.NAMES[i]);
                    List<FootballData.Match> events=FixturesRepository.readMatches(FixturesRepository::download,i,LocalDate.now(java.time.ZoneOffset.UTC));
                    check(events!=null,"real provider match window parsed for "+FootballData.NAMES[i]);
                    List<FootballData.Match> groupedEvents=new FixtureRounds().enrich(FixturesRepository::download,i,events,System.currentTimeMillis());
                    long mapped=groupedEvents.stream().filter(x->!x.roundKey.equals("unknown")).count();
                    check(mapped==events.size()&&!events.isEmpty(),"official round mapping "+mapped+"/"+events.size()+". Unmatched: "+groupedEvents.stream().filter(x->x.roundKey.equals("unknown")).map(x->x.homeName+" / "+x.awayName).collect(java.util.stream.Collectors.joining(", ")));
                    result.putString("provider_"+i,table.size()+" teams, "+events.size()+" matches, "+mapped+" verified round assignments");
                }
                // Render the actual Android view with real data without taking over TV playback.
                ui(()->{
                    view[0].shutdown();view[0]=new FixturesView(getTargetContext(),null);
                    view[0].layout(0,0,1696,620);view[0].setScreenActive(true);view[0].setRunning(true);view[0].setCardsFocused(true);
                });
                waitForLoaded(view[0],"20 teams");
                ui(()->{
                    capture(view[0],"fixtures-epl.png");
                    view[0].move(KeyEvent.KEYCODE_DPAD_RIGHT);
                    for(int i=0;i<20;i++)view[0].move(KeyEvent.KEYCODE_DPAD_DOWN);
                    view[0].select();
                });
                waitForLoaded(view[0],"36 teams");
                ui(()->{
                    capture(view[0],"fixtures-ucl.png");view[0].move(KeyEvent.KEYCODE_DPAD_RIGHT);
                    for(int i=0;i<35;i++)view[0].move(KeyEvent.KEYCODE_DPAD_DOWN);
                    capture(view[0],"fixtures-ucl-last.png");
                });
            }
            result.putString("stream",checks+" checks passed. Mock parser/navigation"+(live?" plus real ESPN feed reads.":" only; no hardware match verification."));
            finish(-1,result);
        }catch(Throwable e){result.putString("stream","FAIL after "+checks+" checks: "+e);finish(1,result);}
        finally{if(view[0]!=null)ui(()->view[0].shutdown());}
    }
    private void waitForLoaded(FixturesView v,String marker)throws Exception{
        for(int i=0;i<400;i++){
            boolean[] loaded={false};ui(()->loaded[0]=v.getContentDescription().toString().contains(marker));
            if(loaded[0])return;Thread.sleep(50);
        }throw new AssertionError("mock data did not arrive: "+marker);
    }
    private void capture(FixturesView v,String filename){
        android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(1696,620,android.graphics.Bitmap.Config.ARGB_8888);
        v.draw(new android.graphics.Canvas(b));
        try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(getTargetContext().getExternalFilesDir(null),filename))){
            b.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
        }catch(Exception e){throw new AssertionError(e);}finally{b.recycle();}
    }
    static JSONObject scoreFixture()throws Exception{
        JSONArray events=new JSONArray();
        for(String id:new String[]{"pre","done","live","live"}){
            boolean playing=id.equals("live"),done=id.equals("done");
            JSONObject type=new JSONObject().put("state",playing?"in":done?"post":"pre").put("completed",done);
            JSONObject status=new JSONObject().put("type",type).put("displayClock","67'");
            JSONArray teams=new JSONArray().put(side("away","CHE","1")).put(side("home","ARS","2"));
            JSONObject c=new JSONObject().put("competitors",teams).put("status",status);
            String date=playing?"2026-12-15T20:00Z":done?"2026-12-15T15:00Z":"2026-12-16T00:00Z";
            events.put(new JSONObject().put("id",id).put("date",date).put("competitions",new JSONArray().put(c)));
        }return new JSONObject().put("events",events);
    }
    private static JSONObject side(String where,String name,String score)throws Exception{
        return new JSONObject().put("homeAway",where).put("team",new JSONObject().put("abbreviation",name)).put("score",score);
    }
    static JSONObject tableFixture(int count)throws Exception{
        JSONArray entries=new JSONArray();
        for(int i=count;i>=1;i--){JSONArray stats=new JSONArray();
            String[] names={"rank","gamesPlayed","pointDifferential","points"};
            for(String name:names)stats.put(new JSONObject().put("name",name).put("displayValue",String.valueOf(name.equals("rank")?i:count-i)));
            entries.put(new JSONObject().put("team",new JSONObject().put("id","team-"+i).put("abbreviation","T"+i)).put("stats",stats));
        }return new JSONObject().put("children",new JSONArray().put(new JSONObject().put("standings",new JSONObject().put("entries",entries))));
    }
}
