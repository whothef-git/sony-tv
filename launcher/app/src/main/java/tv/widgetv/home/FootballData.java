package tv.widgetv.home;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.time.OffsetDateTime;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

/** ESPN wire format is isolated from drawing and navigation. No bundled sample scores. */
final class FootballData {
    static final String[] SLUGS = {"eng.1", "uefa.champions"};
    static final String[] NAMES = {"Premier League", "UEFA Champions League"};
    static final class Match {
        final String id, home, away, score, status, homeName, awayName, roundKey, roundLabel;
        final int season, roundOrder;
        final long kickoff;
        final LocalDate day;
        final boolean live;
        Match(String id, String home, String away, String score, String status, long kickoff, boolean live,
                String homeName,String awayName,int season,String roundKey,String roundLabel,int roundOrder) {
            this.id=id;this.home=home;this.away=away;this.score=score;this.status=status;this.kickoff=kickoff;this.live=live;
            this.day=Instant.ofEpochMilli(kickoff).atZone(ZoneId.of("Asia/Kuala_Lumpur")).toLocalDate();
            this.homeName=homeName;this.awayName=awayName;this.season=season;
            this.roundKey=roundKey;this.roundLabel=roundLabel;this.roundOrder=roundOrder;
        }
        Match withRound(String key,String label,int order){return new Match(id,home,away,score,status,kickoff,live,homeName,awayName,season,key,label,order);}
    }
    static final class Standing {
        final String id, team, played, difference, points;
        final int rank;
        Standing(String id,String team,int rank,String played,String difference,String points) {
            this.id=id;this.team=team;this.rank=rank;this.played=played;this.difference=difference;this.points=points;
        }
    }
    static final class League {
        final List<Match> matches;
        final List<Standing> table;
        final long scoresAt, tableAt;
        final String scoreError, tableError;
        League(List<Match> matches,List<Standing> table,long scoresAt,long tableAt,String scoreError,String tableError) {
            this.matches=Collections.unmodifiableList(new ArrayList<>(matches));
            this.table=Collections.unmodifiableList(new ArrayList<>(table));
            this.scoresAt=scoresAt;this.tableAt=tableAt;this.scoreError=scoreError;this.tableError=tableError;
        }
        static League empty(){return new League(Collections.emptyList(),Collections.emptyList(),0,0,"","");}
        boolean hasLive(){for(Match m:matches)if(m.live)return true;return false;}
    }
    static String team(JSONObject t) {
        String s=t.optString("abbreviation","").trim();
        if(s.isEmpty())s=t.optString("shortDisplayName",t.optString("displayName","—"));
        s=s.toUpperCase(Locale.ROOT);
        return s.length()>5?s.substring(0,5):s;
    }
    static List<Match> matches(JSONObject root) throws JSONException {
        JSONArray events=root.getJSONArray("events");
        List<Match> out=new ArrayList<>();HashSet<String> ids=new HashSet<>();
        for(int i=0;i<events.length();i++) {
            JSONObject e=events.optJSONObject(i);if(e==null)continue;
            try {
                JSONObject c=e.getJSONArray("competitions").getJSONObject(0);
                JSONArray sides=c.getJSONArray("competitors");JSONObject home=null,away=null;
                for(int j=0;j<sides.length();j++) {JSONObject s=sides.getJSONObject(j);
                    if("home".equals(s.optString("homeAway")))home=s;
                    if("away".equals(s.optString("homeAway")))away=s;
                }
                if(home==null||away==null)continue;
                String id=e.getString("id");if(!ids.add(id))continue;
                JSONObject status=c.optJSONObject("status");if(status==null)status=e.getJSONObject("status");
                JSONObject type=status.getJSONObject("type");String state=type.optString("state");
                boolean live="in".equals(state);
                boolean completed=type.optBoolean("completed");
                String name=type.optString("name");
                String label=live?"LIVE "+status.optString("displayClock",""):completed?"FT":"";
                if(name.contains("POSTPONED"))label="Postponed";
                else if(name.contains("CANCELED")||name.contains("CANCELLED"))label="Cancelled";
                else if(name.contains("SUSPENDED"))label="Suspended";
                if(live && (name.contains("HALFTIME")||name.contains("BREAK")))label="LIVE HT";
                String hs=score(home),as=score(away);
                // Pre-game API scores are often 0; never present them as a played 0–0.
                String score=(live||completed)&&!hs.isEmpty()&&!as.isEmpty()?hs+" – "+as:"—";
                out.add(new Match(id,team(home.getJSONObject("team")),team(away.getJSONObject("team")),
                        score,label,OffsetDateTime.parse(e.getString("date")).toInstant().toEpochMilli(),live,
                        home.getJSONObject("team").optString("displayName",team(home.getJSONObject("team"))),
                        away.getJSONObject("team").optString("displayName",team(away.getJSONObject("team"))),
                        e.optJSONObject("season")==null?0:e.getJSONObject("season").optInt("year"),"unknown","Round unavailable",Integer.MAX_VALUE));
            } catch(Exception ignored) { /* A malformed event must not hide the remaining matches. */ }
        }
        // Chronological kickoff order keeps each Malaysia date in one continuous group.
        out.sort(Comparator.comparingLong(m->m.kickoff));
        return out;
    }
    private static String score(JSONObject side) {
        Object v=side.opt("score");if(v instanceof JSONObject)return ((JSONObject)v).optString("displayValue","");
        return v==null||v==JSONObject.NULL?"":String.valueOf(v);
    }
    static List<Standing> standings(JSONObject root) throws JSONException {
        JSONArray entries=findEntries(root);
        if(entries==null||entries.length()==0)throw new JSONException("No league standings");
        List<Standing> out=new ArrayList<>();HashSet<String> ids=new HashSet<>();
        for(int i=0;i<entries.length();i++) {
            JSONObject e=entries.getJSONObject(i),t=e.getJSONObject("team");String id=t.getString("id");
            if(!ids.add(id))continue;
            JSONArray stats=e.getJSONArray("stats");String rank=stat(stats,"rank");
            int n;try{n=Integer.parseInt(rank);}catch(NumberFormatException ex){n=i+1;}
            out.add(new Standing(id,team(t),n,stat(stats,"gamesPlayed"),stat(stats,"pointDifferential"),stat(stats,"points")));
        }
        out.sort(Comparator.comparingInt(s->s.rank));return out;
    }
    private static JSONArray findEntries(JSONObject node) {
        JSONObject table=node.optJSONObject("standings");JSONArray best=table==null?null:table.optJSONArray("entries");
        JSONArray children=node.optJSONArray("children");
        if(children!=null)for(int i=0;i<children.length();i++) {
            JSONObject child=children.optJSONObject(i);if(child==null)continue;
            JSONArray a=findEntries(child);if(a!=null&&(best==null||a.length()>best.length()))best=a;
        }
        return best;
    }
    private static String stat(JSONArray stats,String name) {
        for(int i=0;i<stats.length();i++){JSONObject s=stats.optJSONObject(i);
            if(s!=null&&name.equals(s.optString("name"))) {
                String v=s.optString("displayValue","");if(!v.isEmpty())return v;
                if(s.has("value")&&!s.isNull("value"))return String.valueOf(s.optInt("value"));
            }
        }return "—";
    }
    private FootballData(){}
}
