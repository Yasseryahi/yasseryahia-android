package com.yasseryahia.coach;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * رفع ملفات الحصة للسيرفر على أجزاء (٩٠٠ كيلو) — لو النت قطع، بيكمّل من آخر جزء وصل.
 * السيرفر: coach_upload.php (بيقبل بس ومعاه رمز الجهاز).
 */
public class Uploader {
    public static final String URL_BASE = "https://yasseryahia.com/coach_upload.php";
    private static final int CHUNK = 900 * 1024;   // أقل من ١ ميجا علشان حد السيرفر (nginx) الافتراضي

    public interface Progress { void on(String file, long done, long total); }

    private static String q(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private static String read(InputStream in) throws Exception {
        byte[] buf = new byte[4096];
        StringBuilder sb = new StringBuilder();
        int n;
        while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n, StandardCharsets.UTF_8));
        return sb.toString();
    }

    private static long num(String json, String key) {
        int i = json.indexOf("\"" + key + "\"");
        if (i < 0) return -1;
        int c = json.indexOf(':', i);
        int e = c + 1;
        while (e < json.length() && " -0123456789".indexOf(json.charAt(e)) >= 0) e++;
        try { return Long.parseLong(json.substring(c + 1, e).trim()); } catch (Exception ex) { return -1; }
    }

    /** الحجم اللي وصل السيرفر من الملف ده */
    private static long serverSize(String code, String name) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(URL_BASE + "?code=" + q(code) + "&name=" + q(name)).openConnection();
        c.setConnectTimeout(20000); c.setReadTimeout(30000);
        int http = c.getResponseCode();
        String body = read(http < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        if (http == 403) throw new Exception("الرمز غلط");
        if (http != 200) throw new Exception("السيرفر رد " + http);
        return Math.max(0, num(body, "size"));
    }

    public static void uploadFile(String code, File f, Progress p) throws Exception {
        long total = f.length();
        long off = serverSize(code, f.getName());
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            byte[] buf = new byte[CHUNK];
            while (off < total) {
                raf.seek(off);
                int n = raf.read(buf, 0, (int) Math.min(CHUNK, total - off));
                if (n <= 0) break;
                Exception lastErr = null;
                boolean ok = false;
                for (int attempt = 0; attempt < 5 && !ok; attempt++) {
                    try {
                        HttpURLConnection c = (HttpURLConnection) new URL(URL_BASE + "?code=" + q(code) + "&name=" + q(f.getName())
                                + "&offset=" + off + "&total=" + total).openConnection();
                        c.setRequestMethod("POST");
                        c.setDoOutput(true);
                        c.setConnectTimeout(20000); c.setReadTimeout(60000);
                        c.setFixedLengthStreamingMode(n);
                        c.setRequestProperty("Content-Type", "application/octet-stream");
                        try (OutputStream os = c.getOutputStream()) { os.write(buf, 0, n); }
                        int http = c.getResponseCode();
                        String body = read(http < 400 ? c.getInputStream() : c.getErrorStream());
                        c.disconnect();
                        if (http == 403) throw new Exception("الرمز غلط");
                        long size = num(body, "size");
                        if (http == 200 && size >= 0) { off = size; ok = true; }
                        else if (http == 409 && size >= 0) { off = size; ok = true; }   // السيرفر عنده حجم تاني → نكمّل منه
                        else lastErr = new Exception("السيرفر رد " + http);
                    } catch (Exception e) {
                        if ("الرمز غلط".equals(e.getMessage())) throw e;
                        lastErr = e;
                        Thread.sleep(3000L * (attempt + 1));
                    }
                }
                if (!ok) throw lastErr != null ? lastErr : new Exception("الرفع وقف");
                if (p != null) p.on(f.getName(), off, total);
            }
        }
    }

    /** بعد ما كل ملفات الحصة توصل */
    public static void markDone(String code, String base, String info) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(URL_BASE + "?code=" + q(code) + "&done=" + q(base) + "&info=" + q(info)).openConnection();
        c.setConnectTimeout(20000); c.setReadTimeout(30000);
        int http = c.getResponseCode();
        c.disconnect();
        if (http != 200) throw new Exception("السيرفر رد " + http);
    }

    /** الرمز صح؟ */
    public static boolean checkCode(String code) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(URL_BASE + "?code=" + q(code) + "&ping=1").openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(15000);
            int http = c.getResponseCode();
            c.disconnect();
            return http == 200;
        } catch (Exception e) { return false; }
    }
}
