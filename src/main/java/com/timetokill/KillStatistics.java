package com.timetokill;
import java.util.*;
public class KillStatistics {
    private int legacyCount, legacyRecent;
    private long legacyTicks;
    private final List<Integer> legacyBest = new ArrayList<>(), history = new ArrayList<>();
    private long version;
    public boolean recordKill(int ticks) {
        if(ticks<=0) return false;
        int best=getPersonalBest(); history.add(ticks); version++; return best==0 || ticks<best;
    }
    public int getLegacyCount(){return legacyCount;}
    public long getVersion(){return version;}
    public List<Integer> getHistory(){return new ArrayList<>(history);}
    public boolean deleteKill(int index,long expected){if(version!=expected || index<0 || index>=history.size())return false; history.remove(index);version++;return true;}
    public int getKillCount(){return legacyCount+history.size();}
    public int getMostRecentKill(){return history.isEmpty()?legacyRecent:history.get(history.size()-1);}
    public int getPersonalBest(){List<Integer> b=getFastestKills();return b.isEmpty()?0:b.get(0);}
    public List<Integer> getFastestKills(){List<Integer> b=new ArrayList<>(legacyBest);for(int t:history){b.add(t);Collections.sort(b);if(b.size()>3)b.remove(3);}return b;}
    public double getAverageTicks(){long sum=legacyTicks;for(int t:history)sum+=t;return getKillCount()==0?0:(double)sum/getKillCount();}
    public double getKillsPerHour(){double s=getAverageTicks()*0.6;return s<=0?0:3600/s;}
    public String serialize(){StringBuilder b=new StringBuilder("v2;").append(legacyCount).append(',').append(legacyTicks).append(',').append(legacyRecent);for(int t:legacyBest)b.append(',').append(t);b.append(';');for(int t:history)b.append(t).append(',');return b.toString();}
    public static KillStatistics deserialize(String data){
        if(data==null||data.isEmpty())return null;
        try {
            boolean v2=data.startsWith("v2;");String[] sections=v2?data.split(";",-1):new String[]{"",data,""};if(sections.length!=3)return null;
            String[] a=sections[1].split(",");if(a.length<3||a.length>6)return null;
            KillStatistics s=new KillStatistics();s.legacyCount=Integer.parseInt(a[0]);s.legacyTicks=Long.parseLong(a[1]);s.legacyRecent=Integer.parseInt(a[2]);
            if(s.legacyCount<0||s.legacyTicks<s.legacyCount||a.length-3!=Math.min(3,s.legacyCount)|| (s.legacyCount>0&&(s.legacyRecent<=0||s.legacyRecent>s.legacyTicks)) || (s.legacyCount==0&&(s.legacyTicks!=0||s.legacyRecent!=0)))return null;
            for(int i=3;i<a.length;i++){int t=Integer.parseInt(a[i]);if(t<=0||t>s.legacyTicks)return null;s.legacyBest.add(t);}Collections.sort(s.legacyBest);
            if(!sections[2].isEmpty())for(String x:sections[2].split(",")){int t=Integer.parseInt(x);if(t<=0)return null;s.history.add(t);}
            return s;
        }catch(NumberFormatException e){return null;}
    }
    public static String formatTime(double ticks){long tenths=Math.round(ticks*6);return String.format(Locale.ROOT,"%02d:%02d.%d",tenths/600,(tenths/10)%60,tenths%10);}
}
