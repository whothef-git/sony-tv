package tv.widgetv.home;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.KeyEvent;
import android.view.View;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.List;

/** Compact, bounded football page. Activity owns remote input, as on the existing pages. */
public final class FixturesView extends View {
    private static final int WHITE=Lapis.PLASTER_100,MUTED=Lapis.MIST_400,GOLD=Lapis.GOLD_400,GREEN=0xff7cd5ac;
    private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("HH:mm",Locale.UK).withZone(ZoneId.of("Asia/Kuala_Lumpur"));
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("EEE, dd MMM yyyy",Locale.UK);
    private final Paint normal=new Paint(Paint.ANTI_ALIAS_FLAG),bold=new Paint(Paint.ANTI_ALIAS_FLAG),fill=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect=new RectF();
    private final float d;
    private final FixturesRepository repository;
    private boolean running,active,focused;
    // pane: matches, standings, next-league footer. Each column retains its own position.
    private int league,pane,matchIndex,tableIndex,matchStart;
    private String matchId="";
    public FixturesView(Context context,AttributeSet attrs){
        this(context,attrs,new FixturesRepository());
    }
    FixturesView(Context context,AttributeSet attrs,FixturesRepository repository){
        super(context,attrs);this.repository=repository;d=getResources().getDisplayMetrics().density;
        Typeface face=getResources().getFont(R.font.outfit);
        normal.setTypeface(Typeface.create(face,400,false));bold.setTypeface(Typeface.create(face,500,false));
        normal.setFontVariationSettings("'wght' 400");bold.setFontVariationSettings("'wght' 500");
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        repository.setListener(()->{restoreSelection();describe();invalidate();});describe();
    }
    void setRunning(boolean value){running=value;repository.setActive(running&&active,league);}
    void setScreenActive(boolean value){active=value;if(!value)focused=false;repository.setActive(running&&active,league);invalidate();}
    void setCardsFocused(boolean value){focused=value;describe();invalidate();}
    void shutdown(){repository.shutdown();}
    private FootballData.League data(){return repository.get(league);}
    int selectedLeague(){return league;}
    int selectedPane(){return pane;}
    int selectedTableIndex(){return tableIndex;}
    private int tableHalf(){return league==0?10:9;}
    /** Round and date headings consume their own rows; reserve space before drawing matches. */
    static int matchPageEnd(List<FootballData.Match> matches,int start,float height,float rowH){
        float used=0;int end=start;
        while(end<matches.size()){
            boolean round=end==start||!matches.get(end).roundKey.equals(matches.get(end-1).roundKey);
            boolean heading=round||!matches.get(end).day.equals(matches.get(end-1).day);
            float needed=rowH+(heading?18:0)+(round?20:0);
            if(end>start&&used+needed>height)break;
            used+=needed;end++;
        }
        return end;
    }
    private void restoreSelection(){
        FootballData.League l=data();
        if(!matchId.isEmpty())for(int i=0;i<l.matches.size();i++)if(l.matches.get(i).id.equals(matchId)){matchIndex=i;break;}
        matchIndex=Math.max(0,Math.min(matchIndex,l.matches.size()-1));
        tableIndex=Math.max(0,Math.min(tableIndex,l.table.size()-1));rememberMatch();
    }
    private void rememberMatch(){matchId=data().matches.isEmpty()?"":data().matches.get(matchIndex).id;}
    private void switchLeague(int next){league=next;pane=0;matchIndex=tableIndex=matchStart=0;matchId="";repository.setActive(running&&active,league);describe();invalidate();}
    /** UP at the first row returns to tabs. DOWN through the EPL footer enters Champions League. */
    boolean move(int key){
        FootballData.League l=data();int half=tableHalf(),page=tableIndex/(half*2),start=page*half*2;
        if(key==KeyEvent.KEYCODE_DPAD_UP){
            if(pane==2){pane=0;matchIndex=Math.max(0,l.matches.size()-1);}
            else if(pane==0){if(matchIndex==0)return true;matchIndex--;}
            else if(tableIndex==start||tableIndex==start+half){
                if(page==0)return true;tableIndex-=half*2;
            }else tableIndex--;
        }else if(key==KeyEvent.KEYCODE_DPAD_DOWN){
            if(pane==2){if(league==0)switchLeague(1);}
            else if(pane==0){if(matchIndex<l.matches.size()-1)matchIndex++;else pane=2;}
            else if(tableIndex<l.table.size()-1){
                if(tableIndex==start+half-1 && start+half<l.table.size())tableIndex=start+half;
                else tableIndex++;
            }else pane=2;
        }else if(key==KeyEvent.KEYCODE_DPAD_RIGHT){
            if(pane==0)pane=1;
            else if(pane==1 && tableIndex<start+half && tableIndex+half<l.table.size())tableIndex+=half;
        }else if(key==KeyEvent.KEYCODE_DPAD_LEFT){
            if(pane==1&&tableIndex>=start+half)tableIndex-=half;
            else if(pane==1)pane=0;
            else if(pane==2&&league==1)switchLeague(0);
        }
        rememberMatch();describe();invalidate();return false;
    }
    void select(){if(pane==2)switchLeague(1-league);}
    private void describe(){
        FootballData.League l=data();String selection="";
        if(pane==0&&!l.matches.isEmpty()){FootballData.Match m=l.matches.get(Math.min(matchIndex,l.matches.size()-1));selection=m.roundLabel+". "+DATE.format(m.day)+". "+TIME.format(Instant.ofEpochMilli(m.kickoff))+" Malaysia time. "+m.home+" "+m.score+" "+m.away+". "+m.status;}
        if(pane==1&&!l.table.isEmpty()){FootballData.Standing s=l.table.get(Math.min(tableIndex,l.table.size()-1));selection="Position "+s.rank+" "+s.team+". "+s.points+" points.";}
        if(pane==2)selection=league==0?"Down or OK for UEFA Champions League":"OK or Left for Premier League";
        setContentDescription(FootballData.NAMES[league]+". "+selection+". "+l.matches.size()+" matches. "+l.table.size()+" teams. Scores and standings from ESPN; updates may be delayed. Left and right change columns, up and down browse. Back returns to tabs.");
    }
    private void text(Canvas c,String s,float x,float y,float size,int color,Paint.Align align,boolean strong){
        Paint p=strong?bold:normal;p.setTextSize(size);p.setColor(color);p.setTextAlign(align);c.drawText(s,x,y,p);
    }
    private void panel(Canvas c,float left,float top,float right,float bottom){
        rect.set(left,top,right,bottom);fill.setColor(0xb809182b);fill.setStyle(Paint.Style.FILL);c.drawRoundRect(rect,10,10,fill);
        fill.setStyle(Paint.Style.STROKE);fill.setStrokeWidth(.7f);fill.setColor(0x338eacc3);c.drawRoundRect(rect,10,10,fill);fill.setStyle(Paint.Style.FILL);
    }
    private void highlight(Canvas c,float left,float top,float right,float bottom){
        fill.setColor(0x18d8b46a);rect.set(left,top,right,bottom);c.drawRoundRect(rect,3,3,fill);
        fill.setColor(GOLD);c.drawRect(left,top,left+2,bottom,fill);
    }
    private void line(Canvas c,float left,float right,float y){fill.setColor(0x149fb0cc);fill.setStrokeWidth(.5f);c.drawLine(left,y,right,y,fill);}
    @Override protected void onDraw(Canvas canvas){
        super.onDraw(canvas);canvas.save();canvas.scale(d,d);
        float w=getWidth()/d,h=getHeight()/d;if(w<=0||h<=0){canvas.restore();return;}
        FootballData.League l=data();float gap=12,leftW=(w-gap)*.48f,rightX=leftW+gap;
        text(canvas,FootballData.NAMES[league],0,20,20,WHITE,Paint.Align.LEFT,true);
        text(canvas,"Malaysia time · MYT",w,19,10,MUTED,Paint.Align.RIGHT,false);
        float top=33,bottom=h-34;
        panel(canvas,0,top,leftW,bottom);panel(canvas,rightX,top,w,bottom);
        text(canvas,"Matches",12,top+20,13,WHITE,Paint.Align.LEFT,true);
        text(canvas,"Live table",rightX+12,top+20,13,WHITE,Paint.Align.LEFT,true);
        text(canvas,"ESPN",w-12,top+20,9,MUTED,Paint.Align.RIGHT,false);
        float rowH=Math.max(17,Math.min(22,(bottom-top-76)/10));float first=top+54;
        text(canvas,"TIME / STATUS",12,top+37,8.5f,MUTED,Paint.Align.LEFT,false);
        float home=leftW*.41f,score=leftW*.64f,away=leftW*.86f;
        text(canvas,"HOME",home,top+37,8.5f,MUTED,Paint.Align.CENTER,false);
        text(canvas,"SCORE",score,top+37,8.5f,MUTED,Paint.Align.CENTER,false);
        text(canvas,"AWAY",away,top+37,8.5f,MUTED,Paint.Align.CENTER,false);
        float matchH=22,matchTop=top+45,budget=Math.max(matchH+38,bottom-24-matchTop);
        if(matchIndex<matchStart)matchStart=matchIndex;
        int matchEnd=matchPageEnd(l.matches,matchStart,budget,matchH);
        while(matchIndex>=matchEnd&&matchEnd<l.matches.size()){
            matchStart=matchEnd;matchEnd=matchPageEnd(l.matches,matchStart,budget,matchH);
        }
        float matchY=matchTop;
        for(int i=matchStart;i<matchEnd;i++){
            FootballData.Match m=l.matches.get(i);
            boolean round=i==matchStart||!m.roundKey.equals(l.matches.get(i-1).roundKey);
            if(round){
                text(canvas,m.roundLabel,13,matchY+14,11,GOLD,Paint.Align.LEFT,true);
                matchY+=20;
            }
            if(round||!m.day.equals(l.matches.get(i-1).day)){
                text(canvas,DATE.format(m.day),13,matchY+12,9,MUTED,Paint.Align.LEFT,false);
                matchY+=18;
            }
            float y=matchY+15;
            if(focused&&pane==0&&i==matchIndex)highlight(canvas,7,matchY,leftW-7,matchY+matchH);
            line(canvas,12,leftW-12,matchY);
            text(canvas,TIME.format(Instant.ofEpochMilli(m.kickoff)),13,y,11,WHITE,Paint.Align.LEFT,false);
            text(canvas,m.status,53,y,9,m.live?GREEN:MUTED,Paint.Align.LEFT,false);
            text(canvas,m.home,home,y,12,WHITE,Paint.Align.CENTER,false);
            text(canvas,m.score,score,y,13,WHITE,Paint.Align.CENTER,true);
            text(canvas,m.away,away,y,12,WHITE,Paint.Align.CENTER,false);
            matchY+=matchH;
        }
        if(l.matches.isEmpty())text(canvas,l.scoreError.isEmpty()?l.scoresAt==0?"Loading matches…":"No matches in this period":l.scoreError,12,first+15,12,MUTED,Paint.Align.LEFT,false);
        int half=tableHalf(),page=tableIndex/(half*2),start=page*half*2;
        float tableW=(w-rightX-32)/2;
        for(int col=0;col<2;col++){
            float x=rightX+12+col*(tableW+8);
            text(canvas,"#",x,top+37,9,MUTED,Paint.Align.LEFT,false);
            text(canvas,"Team",x+22,top+37,9,MUTED,Paint.Align.LEFT,false);
            text(canvas,"P",x+tableW*.64f,top+37,9,MUTED,Paint.Align.RIGHT,false);
            text(canvas,"GD",x+tableW*.82f,top+37,9,MUTED,Paint.Align.RIGHT,false);
            text(canvas,"Pts",x+tableW,top+37,9,MUTED,Paint.Align.RIGHT,false);
            for(int row=0;row<half;row++){
                int i=start+col*half+row;if(i>=l.table.size())break;
                FootballData.Standing s=l.table.get(i);float y=first+row*rowH;
                if(focused&&pane==1&&i==tableIndex)highlight(canvas,x-4,y-13,x+tableW+3,y+rowH-13);
                line(canvas,x,x+tableW,y-14);
                text(canvas,String.valueOf(s.rank),x,y+2,10,MUTED,Paint.Align.LEFT,false);
                text(canvas,s.team,x+22,y+2,11,WHITE,Paint.Align.LEFT,false);
                text(canvas,s.played,x+tableW*.64f,y+2,10,MUTED,Paint.Align.RIGHT,false);
                text(canvas,s.difference,x+tableW*.82f,y+2,10,MUTED,Paint.Align.RIGHT,false);
                text(canvas,s.points,x+tableW,y+2,11,WHITE,Paint.Align.RIGHT,true);
            }
        }
        if(l.table.isEmpty())text(canvas,l.tableError.isEmpty()?"Loading standings…":l.tableError,rightX+12,first+15,12,MUTED,Paint.Align.LEFT,false);
        text(canvas,feedStatus(l.scoresAt,l.scoreError),12,bottom-10,9,MUTED,Paint.Align.LEFT,false);
        text(canvas,feedStatus(l.tableAt,l.tableError),rightX+12,bottom-10,9,MUTED,Paint.Align.LEFT,false);
        String count=l.table.isEmpty()?"":(start+1)+"–"+Math.min(l.table.size(),start+half*2)+" / "+l.table.size();
        text(canvas,count,w-12,bottom-10,9,MUTED,Paint.Align.RIGHT,false);
        text(canvas,l.matches.isEmpty()?"":(matchStart+1)+"–"+matchEnd+" / "+l.matches.size()+" matches",0,h-11,9,MUTED,Paint.Align.LEFT,false);
        String hint=pane==1&&l.table.size()>half*2?"↓ Browse all teams":league==0?"↓ UEFA Champions League":"↑ Tabs · OK / ← Premier League";
        if(focused&&pane==2)highlight(canvas,w-242,h-26,w,h-1);
        text(canvas,hint,w-6,h-11,11,GOLD,Paint.Align.RIGHT,false);
        canvas.restore();
    }
    private static String feedStatus(long at,String error){
        if(at==0)return error.isEmpty()?"Connecting to ESPN…":error;
        boolean stale=System.currentTimeMillis()-at>6*60_000;
        return (!error.isEmpty()?"Cached · ":stale?"Stale · ":"Updated ")+TIME.format(Instant.ofEpochMilli(at));
    }
}
