package com.simpleplayer.app;

final class LyricsServicePolicy {
    private LyricsServicePolicy() {}
    static long retryDelay(int status,String retryAfter,int attempt) {
        if(attempt!=0 || (status!=502 && status!=503 && status!=504)) return -1;
        if(retryAfter==null || retryAfter.trim().isEmpty()) return 1000;
        try {
            long seconds=Long.parseLong(retryAfter.trim());
            return seconds>=0 && seconds<=3 ? seconds*1000 : -1;
        } catch(NumberFormatException ignored) { return -1; }
    }
    static String message(int status) {
        if(status==429) return "LRCLIB 请求过于频繁，请稍后重试。";
        if(status>=500 && status<=599) return "LRCLIB 歌词服务或中间网关暂时不可用（"+status+"）。这不代表歌曲没有歌词，请稍后重试。";
        return "LRCLIB 查询失败（"+status+"），请稍后重试。";
    }
}
