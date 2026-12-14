package tv.widgetv.home;

import org.json.JSONArray;
import org.json.JSONObject;
import java.text.Normalizer;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Round assignments from the competition's public feeds, never inferred from calendar weeks. */
final class FixtureRounds {
    static final String TEAMS="https://fantasy.premierleague.com/api/bootstrap-static/";
    static final String EPL="https://fantasy.premierleague.com/api/fixtures/";
    static String uefaUrl(int season,long now){
        LocalDate date=Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).toLocalDate();
        return "https://match.uefa.com/v5/matches?competitionId=1&seasonYear="+(season+1)
                +"&limit=200&offset=0&fromDate="+date.minusDays(9)+"&toDate="+date.plusDays(16);
    }
    static final class Round {
        final String home,away,key,label;final long kickoff;final int order;
        Round(String home,String away,long kickoff,String key,String label,int order){
            this.home=identity(home);this.away=identity(away);this.kickoff=kickoff;this.key=key;this.label=label;this.order=order;
        }
    }
    private final List<Round>[] cached;
    private final long[] due={0,0},loaded={0,0};
    private int uefaSeason;
    @SuppressWarnings("unchecked") FixtureRounds(){cached=(List<Round>[])new List<?>[]{new ArrayList<Round>(),new ArrayList<Round>()};}
    List<FootballData.Match> enrich(FixturesRepository.Transport transport,int league,List<FootballData.Match> matches,long now){
        if(matches.isEmpty())return matches;
        int season=matches.get(0).season;
        if(now>=due[league]||(league==1&&season!=uefaSeason)){
            try {
                List<Round> result=league==0?epl(transport.get(TEAMS),transport.get(EPL).getJSONArray("items")):
                        uefa(transport.get(uefaUrl(season,now)).getJSONArray("items"));
                if(result.isEmpty())throw new IllegalStateException("No round metadata");
                cached[league]=result;loaded[league]=now;due[league]=now+15*60_000;
                if(league==1)uefaSeason=season;
            }catch(Exception ignored){due[league]=now+60_000;}
        }
        // A metadata outage must not remove otherwise working scores or invent a round number.
        List<Round> valid=now-loaded[league]<6*60*60_000L?cached[league]:new ArrayList<>();
        if(league==1&&season!=uefaSeason)valid=new ArrayList<>();
        return apply(matches,valid);
    }
    static List<Round> epl(JSONObject bootstrap,JSONArray fixtures)throws Exception{
        Map<Integer,String> teams=new HashMap<>();JSONArray entries=bootstrap.getJSONArray("teams");
        for(int i=0;i<entries.length();i++){JSONObject t=entries.getJSONObject(i);teams.put(t.getInt("id"),t.getString("name"));}
        List<Round> result=new ArrayList<>();
        for(int i=0;i<fixtures.length();i++){
            JSONObject f=fixtures.getJSONObject(i);int week=f.optInt("event");
            String home=teams.get(f.optInt("team_h")),away=teams.get(f.optInt("team_a"));
            if(week<=0||home==null||away==null||f.isNull("kickoff_time"))continue;
            try{long time=OffsetDateTime.parse(f.getString("kickoff_time")).toInstant().toEpochMilli();
                result.add(new Round(home,away,time,"epl-"+week,"Gameweek "+week,week));
            }catch(Exception ignored){}
        }return result;
    }
    static List<Round> uefa(JSONArray fixtures)throws Exception{
        List<Round> result=new ArrayList<>();
        for(int i=0;i<fixtures.length();i++)try{
            JSONObject f=fixtures.getJSONObject(i),day=f.getJSONObject("matchday"),round=f.getJSONObject("round");
            int sequence=day.getInt("sequenceNumber");
            String label=day.optString("longName");
            JSONObject translations=day.optJSONObject("translations");
            if(translations!=null&&translations.optJSONObject("longName")!=null)
                label=translations.getJSONObject("longName").optString("EN",label);
            if(label.isEmpty())continue;
            String phase=round.optJSONObject("metaData")==null?"":round.getJSONObject("metaData").optString("name","");
            if(!phase.isEmpty()&&!label.toLowerCase(Locale.ROOT).contains(phase.toLowerCase(Locale.ROOT)))label=phase+" · "+label;
            result.add(new Round(f.getJSONObject("homeTeam").getString("internationalName"),
                    f.getJSONObject("awayTeam").getString("internationalName"),
                    OffsetDateTime.parse(f.getJSONObject("kickOffTime").getString("dateTime")).toInstant().toEpochMilli(),
                    "uefa-"+day.getString("seasonYear")+"-"+day.getString("id"),label,
                    round.getInt("orderInCompetition")*100+sequence));
        }catch(Exception ignored){}
        return result;
    }
    static List<FootballData.Match> apply(List<FootballData.Match> matches,List<Round> rounds){
        List<FootballData.Match> result=new ArrayList<>();
        for(FootballData.Match m:matches){
            String home=identity(m.homeName),away=identity(m.awayName);Round found=null;
            for(Round r:rounds)if(home.equals(r.home)&&away.equals(r.away)&&Math.abs(m.kickoff-r.kickoff)<=36*60*60_000L){
                if(found!=null&&!found.key.equals(r.key)){found=null;break;}found=r;
            }
            result.add(found==null?m.withRound("unknown","Round unavailable",Integer.MAX_VALUE):m.withRound(found.key,found.label,found.order));
        }
        result.sort(Comparator.comparingInt((FootballData.Match m)->m.roundOrder).thenComparing(m->m.roundKey).thenComparingLong(m->m.kickoff));
        return result;
    }
    /** Explicit name equivalences only; abbreviations can collide (e.g. ESPN's MUN). */
    static String identity(String name){
        String s=Normalizer.normalize(name,Normalizer.Form.NFD).replaceAll("\\p{M}","").toLowerCase(Locale.ROOT).replace('ø','o')
                .replaceAll("\\b(fc|afc|fk|ac|as|cf|sc|sl)\\b","").replaceAll("[^a-z0-9]","");
        switch(s){
            case "manchestercity":case "mancity":return "mancity";
            case "manchesterunited":case "manutd":return "manutd";
            case "bayernmunich":case "bayernmunchen":return "bayern";
            case "brightonandhovealbion":case "brightonhovealbion":case "brighton":return "brighton";
            case "tottenhamhotspur":case "spurs":return "tottenham";
            case "newcastleunited":case "newcastle":return "newcastle";
            case "leedsunited":case "leeds":return "leeds";
            case "nottinghamforest":case "nottmforest":return "nottinghamforest";
            case "parissaintgermain":case "paris":return "paris";
            case "internazionale":case "inter":return "inter";
            case "atleticomadrid":case "atleti":return "atletico";
            case "borussiadortmund":case "bdortmund":return "dortmund";
            case "slovanbratislava":case "sbratislava":return "bratislava";
            case "shakhtardonetsk":case "shakhtar":return "shakhtar";
            case "slaviaprague":case "slaviapraha":return "slavia";
            case "psveindhoven":case "psv":return "psv";
            case "feyenoordrotterdam":case "feyenoord":return "feyenoord";
            case "lasklinz":case "lask":return "lask";
            case "rclens":case "lens":return "lens";
            case "vfbstuttgart":case "stuttgart":return "stuttgart";
            case "rbleipzig":case "leipzig":return "leipzig";
            default:return s;
        }
    }
}
