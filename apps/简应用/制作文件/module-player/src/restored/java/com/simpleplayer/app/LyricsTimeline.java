package com.simpleplayer.app;

import java.util.*;
import java.util.regex.*;

final class LyricsTimeline {
    final ArrayList<String> lines=new ArrayList<>();
    final ArrayList<Long> times=new ArrayList<>();
    static LyricsTimeline parse(String source) {
        LyricsTimeline result=new LyricsTimeline();
        Pattern stamp=Pattern.compile("\\[(\\d{1,4}):(\\d{2})(?:[.:](\\d{1,3}))?\\]");
        ArrayList<Object[]> timed=new ArrayList<>();
        long offset=0;
        Matcher shift=Pattern.compile("\\[offset:([+-]?\\d+)\\]",Pattern.CASE_INSENSITIVE).matcher(source);
        if(shift.find()) try { offset=Long.parseLong(shift.group(1)); } catch(NumberFormatException ignored) {}
        for(String line:source.split("\\r?\\n")) {
            Matcher match=stamp.matcher(line);
            String text=stamp.matcher(line).replaceAll("").trim();
            while(match.find()) {
                String fraction=match.group(3);
                long millis=Long.parseLong(match.group(1))*60000+Long.parseLong(match.group(2))*1000;
                if(fraction!=null) millis+=Integer.parseInt((fraction+"00").substring(0,3));
                if(!text.isEmpty()) timed.add(new Object[]{Math.max(0,millis-offset),text});
            }
        }
        if(!timed.isEmpty()) {
            Collections.sort(timed,(a,b)->Long.compare((Long)a[0],(Long)b[0]));
            for(Object[] line:timed) { result.times.add((Long)line[0]); result.lines.add((String)line[1]); }
        } else for(String line:source.split("\\r?\\n")) {
            if(!line.trim().isEmpty() && !line.trim().matches("\\[(ar|ti|al|by|offset):.*\\]")) result.lines.add(line.trim());
        }
        return result;
    }
    int current(long position) {
        int found=-1;
        for(int i=0;i<times.size() && times.get(i)<=position;i++) found=i;
        return found;
    }
}
