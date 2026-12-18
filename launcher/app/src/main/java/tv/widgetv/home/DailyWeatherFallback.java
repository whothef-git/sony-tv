package tv.widgetv.home;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.util.Locale;

/** Official MET Malaysia daily forecasts. Never manufactures current/hourly observations. */
final class DailyWeatherFallback {
    static Weather.Forecast parse(JSONArray rows,String city,long now,long updated)throws Exception{
        return parse(rows,city,now,updated,false);
    }
    static Weather.Forecast parse(JSONArray rows,String city,long now,long updated,boolean fahrenheit)throws Exception{
        LocalDate today=java.time.Instant.ofEpochMilli(now).atZone(JakimProvider.MALAYSIA).toLocalDate();
        Weather.Forecast out=new Weather.Forecast();out.source="MET Malaysia · data.gov.my";out.dailyOnly=true;out.updated=updated;
        java.util.Map<LocalDate,JSONObject> days=new java.util.TreeMap<>();
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.getJSONObject(i),location=row.getJSONObject("location");
            if(!city.equalsIgnoreCase(location.optString("location_name")))continue;
            LocalDate date=LocalDate.parse(row.getString("date"));
            if(date.isBefore(today))continue;days.put(date,row);
        }
        if(!days.containsKey(today))throw new IllegalArgumentException("No forecast for today");
        for(java.util.Map.Entry<LocalDate,JSONObject> entry:days.entrySet()){
            if(out.days.size()>=5)break;
            JSONObject row=entry.getValue();int min=row.getInt("min_temp"),max=row.getInt("max_temp");
            if(min < -60 || max>65 || max<min)throw new IllegalArgumentException("Invalid daily range");
            if(fahrenheit){min=(int)Math.round(min*1.8+32);max=(int)Math.round(max*1.8+32);}
            out.days.add(new Weather.Day(entry.getKey().atStartOfDay(JakimProvider.MALAYSIA).toInstant().toEpochMilli(),
                    min,max,code(row.getString("summary_forecast")),-1));
            if(entry.getKey().equals(today))out.periodCodes=new int[]{code(row.getString("morning_forecast")),
                    code(row.getString("afternoon_forecast")),code(row.getString("night_forecast"))};
        }
        if(out.days.isEmpty())throw new IllegalArgumentException("Empty daily forecast");
        return out;
    }
    static int code(String description){
        String s=description.toLowerCase(Locale.ROOT);
        if(s.contains("ribut")||s.contains("thunder"))return 95;
        if(s.contains("tiada hujan")||s.contains("no rain"))return -1;
        if(s.contains("hujan")||s.contains("rain"))return 61;
        if(s.contains("cerah")||s.contains("clear"))return 0;
        return -2;
    }
    static String label(int code){return code==95?"Thunderstorms forecast":code==61?"Rain forecast":code==0?"Clear forecast":code==-1?"No rain forecast":"Outlook unavailable";}
    static String shortLabel(int code){return code==95?"Thunderstorms":code==61?"Rain":code==0?"Clear":code==-1?"No rain":"—";}
    private DailyWeatherFallback(){}
}
