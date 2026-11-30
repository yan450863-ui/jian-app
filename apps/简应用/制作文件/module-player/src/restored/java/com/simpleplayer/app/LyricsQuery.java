package com.simpleplayer.app;

/** Search-only cleanup; never renames files or changes displayed metadata. */
final class LyricsQuery {
    private LyricsQuery() {}
    static String clean(String value) {
        if(value==null) return "";
        return value.replaceAll("(?i)%20", " ").replaceAll("(?i)%5f", " ")
            .replace('_',' ').replace('＿',' ').replace('\u00a0',' ').replace('\u3000',' ')
            .replaceAll("[\\s\\p{Z}]+", " ").trim();
    }
    static String filename(String name) {
        String result=clean(name).replaceFirst("(?i)\\.(mp3|flac|m4a|aac|wav|ogg|opus|wma|amr|aiff|ape)$", "").trim();
        // Common download filename: title-artist-longNumericId. Keep years and other short numbers.
        result=result.replaceFirst("^(.+)-([^-]+)-[0-9]{5,}$", "$1 $2");
        // Remove only explicit trailing quality labels, not Live/Remix/version names.
        return result.replaceFirst("(?i)\\s*[\\[（(【](?:无损|高音质|HQ|SQ|FLAC|MP3|(?:128|192|256|320)\\s*kbps)[\\]）)】]$", "")
            .replaceFirst("\\s+[-–—]\\s+", " ").trim();
    }
    static String build(String title,String artist,String name) {
        String song=clean(title);
        String rawName=clean(name);
        String nameWithoutExtension=rawName.replaceFirst("(?i)\\.(mp3|flac|m4a|aac|wav|ogg|opus|wma|amr|aiff|ape)$", "").trim();
        if(song.isEmpty() || song.equals(rawName) || song.equals(nameWithoutExtension)) song=filename(name);
        String singer=clean(artist);
        if(singer.equalsIgnoreCase("<unknown>") || singer.equals("未知歌手") || singer.equalsIgnoreCase("unknown")) singer="";
        if(!singer.isEmpty() && !(" "+song.toLowerCase(java.util.Locale.ROOT)+" ")
                .contains(" "+singer.toLowerCase(java.util.Locale.ROOT)+" "))
            song=(song+" "+singer).trim();
        return song;
    }
}
