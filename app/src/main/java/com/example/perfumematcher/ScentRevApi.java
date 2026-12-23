package com.example.perfumematcher;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;

/**
 * מביא בשמים מ-ScentRev API:
 * 1) search_fragrances למציאת המותג/שם/slug
 * 2) get_fragrance_profile (וגיבוי ל-get_note_pyramid / get_accords) למילוי הפרטים המלאים
 */
public class ScentRevApi {
    private static final String API_KEY = "frag_live_pJBX9ras9VSgfHvG9IGGyjEs_JhpLd2l";
    private static final String BASE_URL = "https://api.scentrev.com/rpc/";
    private static final String TAG = "ScentRevApi";
    private static final int MAX_PROFILES = 3;

    /** אובייקט עוטף פשוט לבושם אחד (מונע בעיות העתקה של סוגריים משולשים כפולים) */
    public static class PerfumeItem {
        public final Map<String, Object> fields = new HashMap<>();
    }

    public interface Callback {
        void onSuccess(List<PerfumeItem> perfumes);
        void onError(String message);
    }

    private static class HttpResult {
        final int code;
        final String body;

        HttpResult(int code, String body) {
            this.code = code;
            this.body = body;
        }
    }

    /** מחפש ברקע (Thread), משלים פרטים מלאים לכל בושם, ומחזיר למסך הראשי */
    public static void search(String query, Callback cb) {
        Handler main = new Handler(Looper.getMainLooper());

        new Thread(() -> {
            try {
                // 1. חיפוש ראשוני
                JSONObject searchPayload = new JSONObject()
                        .put("query", query.trim())
                        .put("limit", MAX_PROFILES);
                HttpResult searchRes = postRpc("search_fragrances", searchPayload);

                if (searchRes.code >= 400) {
                    String err = (searchRes.code == 401) ? "המפתח של ScentRev לא תקין (401)"
                            : (searchRes.code == 403) ? "הגישה נדחתה מהשרת (403)"
                              : (searchRes.code == 429) ? "נגמרה המכסה היומית של ScentRev"
                                : "שגיאה מהשרת (" + searchRes.code + ")";
                    main.post(() -> cb.onError(err));
                    return;
                }

                JSONArray arr = extractArray(searchRes.body);
                List<PerfumeItem> out = new ArrayList<>();
                int count = Math.min(arr.length(), MAX_PROFILES);

                for (int i = 0; i < count; i++) {
                    JSONObject summary = arr.optJSONObject(i);
                    if (summary == null) continue;

                    PerfumeItem item = new PerfumeItem();
                    Map<String, Object> map = item.fields;
                    fillFromObject(map, summary);

                    // 2. השלמת פרופיל מלא לפי slug
                    String slug = findSlug(summary);
                    if (!slug.isEmpty()) {
                        enrichBySlug(map, slug);
                    }

                    // בלי שם אין טעם לשמור
                    if (isBlank(map.get("Perfume"))) continue;

                    // ערכי ברירת מחדל כדי ש-Perfume.from() יקרא הכול נקי
                    if (isBlank(map.get("Brand"))) map.put("Brand", "Unknown");
                    if (isBlank(map.get("Gender"))) map.put("Gender", "unisex");
                    if (!map.containsKey("Country")) map.put("Country", "");
                    if (!map.containsKey("Year")) map.put("Year", 0);
                    if (!map.containsKey("Rating Value")) map.put("Rating Value", 0.0);
                    if (!map.containsKey("Rating Count")) map.put("Rating Count", 0);
                    if (!map.containsKey("Top")) map.put("Top", "");
                    if (!map.containsKey("Middle")) map.put("Middle", "");
                    if (!map.containsKey("Base")) map.put("Base", "");

                    // קישור ישיר ל-Fragrantica אם השרת החזיר, אחרת חיפוש ממוקד ב-Google
                    if (isBlank(map.get("url"))) {
                        String fallbackUrl = buildFragranticaFallbackUrl(
                                String.valueOf(map.get("Brand")),
                                String.valueOf(map.get("Perfume")));
                        map.put("url", fallbackUrl);
                    }

                    out.add(item);
                }

                main.post(() -> cb.onSuccess(out));
            } catch (Exception e) {
                Log.e(TAG, "Error", e);
                main.post(() -> cb.onError("שגיאת חיבור: " + e.getMessage()));
            }
        }).start();
    }

    /** קורא ל-get_fragrance_profile ובמקרה שחסרים תווים/אקורדים משלים מנקודות הקצה הייעודיות */
    private static void enrichBySlug(Map<String, Object> map, String slug) {
        try {
            JSONObject slugPayload = new JSONObject().put("fragrance_slug", slug);

            HttpResult profRes = postRpc("get_fragrance_profile", slugPayload);
            if (profRes.code == 200 && !profRes.body.trim().isEmpty()) {
                fillFromObject(map, unwrapObject(profRes.body));
            }

            boolean noNotes = isBlank(map.get("Top"))
                    && isBlank(map.get("Middle"))
                    && isBlank(map.get("Base"));
            if (noNotes) {
                HttpResult pyrRes = postRpc("get_note_pyramid", slugPayload);
                if (pyrRes.code == 200 && !pyrRes.body.trim().isEmpty()) {
                    fillNotes(map, unwrapObject(pyrRes.body));
                }
            }

            if (isBlank(map.get("mainaccord1"))) {
                HttpResult accRes = postRpc("get_accords", slugPayload);
                if (accRes.code == 200 && !accRes.body.trim().isEmpty()) {
                    fillAccordsRaw(map, accRes.body);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Enrich failed for slug=" + slug + ": " + e.getMessage());
        }
    }

    private static HttpResult postRpc(String rpcName, JSONObject payload) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(BASE_URL + rpcName);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("Authorization", "Bearer " + API_KEY);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", "PerfumeMatcherAndroid/1.0");
            conn.setDoOutput(true);

            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }

            int code = conn.getResponseCode();
            InputStream stream = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String raw = "";
            if (stream != null) {
                try (Scanner sc = new Scanner(stream, "UTF-8").useDelimiter("\\A")) {
                    raw = sc.hasNext() ? sc.next() : "";
                }
            }
            Log.d(TAG, rpcName + " HTTP " + code + ": " + raw);
            return new HttpResult(code, raw);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ================= פירוק גמיש של JSON =================

    private static void fillFromObject(Map<String, Object> map, JSONObject o) {
        if (o == null) return;
        fillIdentity(map, o);
        fillRating(map, o);
        fillNotes(map, o);
        fillAccords(map, o);

        for (String subKey : new String[]{"identity", "fragrance", "basic", "metadata", "profile", "info"}) {
            JSONObject sub = o.optJSONObject(subKey);
            if (sub != null) {
                fillIdentity(map, sub);
                fillRating(map, sub);
                fillNotes(map, sub);
                fillAccords(map, sub);
            }
        }
        for (String subKey : new String[]{"links", "sources", "external_links"}) {
            JSONObject sub = o.optJSONObject(subKey);
            if (sub != null) fillUrl(map, sub);
        }
    }

    private static void fillIdentity(Map<String, Object> map, JSONObject o) {
        putIfMissing(map, "Perfume", firstText(o, "name", "fragrance_name", "perfume", "title"));
        String brand = extractBrand(o);
        putIfMissing(map, "Brand", brand);
        putIfMissing(map, "Country", firstText(o, "country", "brand_country", "origin"));

        for (String gk : new String[]{"gender", "gender_lean", "target_gender"}) {
            if (!o.isNull(gk)) {
                putGender(map, o.opt(gk));
                if (!isBlank(map.get("Gender"))) break;
            }
        }

        int curYear = parseIntSafe(map.get("Year"));
        if (curYear == 0) {
            int y = firstInt(o, "year", "release_year", "launch_year");
            if (y >= 1800 && y <= 2100) map.put("Year", y);
        }

        fillUrl(map, o);
    }

    private static String extractBrand(JSONObject o) {
        for (String k : new String[]{"brand", "brand_name", "house"}) {
            if (o.isNull(k)) continue;
            Object val = o.opt(k);
            if (val instanceof JSONObject) {
                String n = firstText((JSONObject) val, "name", "brand_name", "title");
                if (!n.isEmpty()) return n;
            } else {
                String s = String.valueOf(val).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            }
        }
        return "";
    }

    private static void putGender(Map<String, Object> map, Object raw) {
        if (raw == null || raw == JSONObject.NULL) return;
        String g = (raw instanceof JSONObject)
                ? firstText((JSONObject) raw, "category", "label", "value", "gender", "gender_lean")
                : String.valueOf(raw).trim();
        String low = g.toLowerCase(Locale.ROOT);
        if (low.isEmpty() || "null".equals(low)) return;
        if (low.contains("unisex") || low.contains("both") || low.contains("shared")) {
            map.put("Gender", "unisex");
        } else if (low.contains("female") || low.contains("women") || low.contains("woman")
                || low.contains("feminine") || low.equals("f")) {
            map.put("Gender", "women");
        } else if (low.contains("male") || low.contains("men") || low.contains("man")
                || low.contains("masculine") || low.equals("m")) {
            map.put("Gender", "men");
        }
    }

    /** שומר קישור רק אם הוא מצביע ישירות ל-Fragrantica */
    private static void fillUrl(Map<String, Object> map, JSONObject o) {
        if (!isBlank(map.get("url"))) return;
        for (String k : new String[]{"fragrantica_url", "fragrantica_link", "source_url", "url", "page_url", "link"}) {
            if (o.isNull(k)) continue;
            String u = o.optString(k).trim();
            String low = u.toLowerCase(Locale.ROOT);
            if ((low.startsWith("http://") || low.startsWith("https://")) && low.contains("fragrantica")) {
                map.put("url", u);
                return;
            }
        }
    }

    private static void fillRating(Map<String, Object> map, JSONObject o) {
        fillRatingSingleLevel(map, o);
        for (String subKey : new String[]{"metrics", "ratings", "community", "scores", "appreciation"}) {
            JSONObject sub = o.optJSONObject(subKey);
            if (sub != null) fillRatingSingleLevel(map, sub);
        }
    }

    private static void fillRatingSingleLevel(Map<String, Object> map, JSONObject o) {
        double curRating = parseDoubleSafe(map.get("Rating Value"));
        int curCount = parseIntSafe(map.get("Rating Count"));

        for (String k : new String[]{"rating", "avg_rating", "star_rating", "community_rating", "rating_value"}) {
            if (o.isNull(k)) continue;
            Object val = o.opt(k);
            if (val instanceof JSONObject) {
                JSONObject ro = (JSONObject) val;
                double sc = firstDouble(ro, "score", "value", "avg", "rating");
                if (sc > 0 && curRating == 0) {
                    if (sc <= 1.0) sc = sc * 5.0; // לפי ScentRev: דירוג הוא *5 ולא *10
                    curRating = Math.round(sc * 100.0) / 100.0;
                    map.put("Rating Value", curRating);
                }
                int nr = firstInt(ro, "n_records", "count", "votes", "rating_count", "vote_count");
                if (nr > 0 && curCount == 0) {
                    curCount = nr;
                    map.put("Rating Count", curCount);
                }
            } else {
                double sc = parseDoubleSafe(val);
                if (sc > 0 && curRating == 0) {
                    if (sc <= 1.0) sc = sc * 5.0;
                    curRating = Math.round(sc * 100.0) / 100.0;
                    map.put("Rating Value", curRating);
                }
            }
        }

        if (curCount == 0) {
            int nr = firstInt(o, "rating_count", "rating_votes", "vote_count", "votes_count", "n_records");
            if (nr > 0) map.put("Rating Count", nr);
        }
    }

    private static void fillNotes(Map<String, Object> map, JSONObject o) {
        if (o == null) return;
        fillNotesFromObject(map, o);

        for (String k : new String[]{"notes", "note_pyramid", "pyramid", "notes_pyramid", "olfactory_pyramid"}) {
            JSONObject sub = o.optJSONObject(k);
            if (sub != null) {
                fillNotesFromObject(map, sub);
                JSONObject inner = sub.optJSONObject("pyramid");
                if (inner != null) fillNotesFromObject(map, inner);
            }
        }

        // גיבוי לבושם ליניארי עם רשימת תווים שטוחה בלי חלוקה לראש/לב/בסיס
        if (isBlank(map.get("Top")) && isBlank(map.get("Middle")) && isBlank(map.get("Base"))) {
            for (String k : new String[]{"notes", "all_notes", "list"}) {
                JSONArray flat = o.optJSONArray(k);
                if (flat != null) {
                    putIfMissing(map, "Middle", arrayToText(flat));
                    if (!isBlank(map.get("Middle"))) return;
                }
            }
        }
    }

    private static void fillNotesFromObject(Map<String, Object> map, JSONObject n) {
        putIfMissing(map, "Top", notesText(n, "top_notes", "top", "head_notes", "head", "opening"));
        putIfMissing(map, "Middle", notesText(n, "heart_notes", "middle_notes", "heart", "middle", "mid_notes", "mid"));
        putIfMissing(map, "Base", notesText(n, "base_notes", "base", "drydown", "dry_down"));
    }

    private static void fillAccordsRaw(Map<String, Object> map, String raw) {
        try {
            String s = raw.trim();
            if (s.startsWith("[")) {
                writeAccordsArray(map, new JSONArray(s));
                return;
            }
            JSONObject obj = unwrapObject(s);
            fillAccords(map, obj);
            if (isBlank(map.get("mainaccord1"))) {
                writeAccordsObject(map, obj);
            }
        } catch (Exception ignored) { }
    }

    private static void fillAccords(Map<String, Object> map, JSONObject o) {
        if (o == null || !isBlank(map.get("mainaccord1"))) return;
        for (String k : new String[]{"accords", "main_accords", "dominant_accords", "top_accords"}) {
            if (o.isNull(k)) continue;
            JSONArray arr = o.optJSONArray(k);
            if (arr != null) {
                writeAccordsArray(map, arr);
                if (!isBlank(map.get("mainaccord1"))) return;
            }
            JSONObject obj = o.optJSONObject(k);
            if (obj != null) {
                writeAccordsObject(map, obj);
                if (!isBlank(map.get("mainaccord1"))) return;
            }
        }
    }

    private static void writeAccordsArray(Map<String, Object> map, JSONArray arr) {
        int idx = 1;
        for (int i = 0; i < arr.length() && idx <= 5; i++) {
            Object el = arr.opt(i);
            String a = (el instanceof JSONObject)
                    ? firstText((JSONObject) el, "name", "accord", "label", "title", "value")
                    : String.valueOf(el).trim();
            if (!a.isEmpty() && !"null".equalsIgnoreCase(a)) {
                map.put("mainaccord" + idx, a.toLowerCase(Locale.ROOT));
                idx++;
            }
        }
    }

    private static void writeAccordsObject(Map<String, Object> map, JSONObject obj) {
        int idx = 1;
        Iterator<String> it = obj.keys();
        while (it.hasNext() && idx <= 5) {
            String key = it.next();
            if (key == null) continue;
            String low = key.toLowerCase(Locale.ROOT);
            if (low.equals("slug") || low.equals("fragrance_slug") || low.equals("name")
                    || low.equals("brand") || low.equals("status") || low.equals("message")
                    || low.equals("n_records") || low.equals("scale") || low.equals("data")) {
                continue;
            }
            Object val = obj.opt(key);
            if (val instanceof Number) {
                map.put("mainaccord" + idx, low);
                idx++;
            }
        }
    }

    // ================= עזרים =================

    private static String findSlug(JSONObject o) {
        String s = firstText(o, "fragrance_slug", "slug");
        if (!s.isEmpty()) return s;
        JSONObject nested = o.optJSONObject("fragrance");
        return nested == null ? "" : firstText(nested, "fragrance_slug", "slug");
    }

    private static JSONArray extractArray(String raw) throws Exception {
        String s = raw.trim();
        if (s.isEmpty()) return new JSONArray();
        if (s.startsWith("[")) return new JSONArray(s);

        JSONObject root = new JSONObject(s);
        JSONArray found = findArrayInObject(root);
        if (found != null) return found;

        JSONObject dataObj = root.optJSONObject("data");
        if (dataObj != null) {
            found = findArrayInObject(dataObj);
            if (found != null) return found;
        }
        if (root.has("name") || root.has("fragrance_name") || root.has("slug") || root.has("fragrance_slug")) {
            return new JSONArray().put(root);
        }
        return new JSONArray();
    }

    private static JSONArray findArrayInObject(JSONObject root) {
        for (String key : new String[]{"results", "data", "items", "fragrances", "matches", "rows"}) {
            JSONArray a = root.optJSONArray(key);
            if (a != null) return a;
        }
        Iterator<String> it = root.keys();
        while (it.hasNext()) {
            JSONArray a = root.optJSONArray(it.next());
            if (a != null && a.length() > 0 && a.optJSONObject(0) != null) return a;
        }
        return null;
    }

    private static JSONObject unwrapObject(String raw) throws Exception {
        String s = raw.trim();
        if (s.isEmpty()) return new JSONObject();
        if (s.startsWith("[")) {
            JSONArray a = new JSONArray(s);
            return (a.length() > 0 && a.optJSONObject(0) != null) ? a.optJSONObject(0) : new JSONObject();
        }
        JSONObject root = new JSONObject(s);
        for (int depth = 0; depth < 2; depth++) {
            boolean unwrapped = false;
            for (String key : new String[]{"data", "profile", "result", "fragrance", "item"}) {
                JSONObject sub = root.optJSONObject(key);
                if (sub != null) {
                    root = sub;
                    unwrapped = true;
                    break;
                }
            }
            if (!unwrapped) break;
        }
        return root;
    }

    private static String buildFragranticaFallbackUrl(String brand, String name) {
        try {
            String q = "site:fragrantica.com " + (brand.equals("Unknown") ? "" : brand + " ") + name;
            return "https://www.google.com/search?q=" + URLEncoder.encode(q.trim(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String firstText(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.isNull(k)) {
                Object val = o.opt(k);
                if (val instanceof JSONObject || val instanceof JSONArray) continue;
                String v = String.valueOf(val).trim();
                if (!v.isEmpty() && !"null".equalsIgnoreCase(v)) return v;
            }
        }
        return "";
    }

    private static double firstDouble(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.isNull(k)) {
                double d = parseDoubleSafe(o.opt(k));
                if (d > 0) return d;
            }
        }
        return 0;
    }

    private static int firstInt(JSONObject o, String... keys) {
        for (String k : keys) {
            if (!o.isNull(k)) {
                int v = parseIntSafe(o.opt(k));
                if (v > 0) return v;
            }
        }
        return 0;
    }

    private static double parseDoubleSafe(Object val) {
        if (val == null || val == JSONObject.NULL) return 0;
        try {
            double d = (val instanceof Number) ? ((Number) val).doubleValue()
                    : Double.parseDouble(String.valueOf(val).trim());
            return (Double.isNaN(d) || Double.isInfinite(d)) ? 0 : d;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int parseIntSafe(Object val) {
        if (val == null || val == JSONObject.NULL) return 0;
        try {
            if (val instanceof Number) return ((Number) val).intValue();
            return (int) Math.round(Double.parseDouble(String.valueOf(val).trim()));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String notesText(JSONObject o, String... keys) {
        for (String k : keys) {
            if (o.isNull(k)) continue;
            Object val = o.opt(k);
            if (val instanceof JSONArray) {
                String joined = arrayToText((JSONArray) val);
                if (!joined.isEmpty()) return joined;
            } else if (!(val instanceof JSONObject)) {
                String s = String.valueOf(val).trim();
                if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) return s;
            }
        }
        return "";
    }

    private static String arrayToText(JSONArray a) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            Object el = a.opt(i);
            String s = (el instanceof JSONObject)
                    ? firstText((JSONObject) el, "name", "note", "label", "value")
                    : String.valueOf(el).trim();
            if (!s.isEmpty() && !"null".equalsIgnoreCase(s)) parts.add(s);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static boolean isBlank(Object val) {
        if (val == null) return true;
        String s = String.valueOf(val).trim();
        return s.isEmpty() || "null".equalsIgnoreCase(s);
    }

    private static void putIfMissing(Map<String, Object> map, String key, String value) {
        if (isBlank(map.get(key)) && value != null && !value.trim().isEmpty()) {
            map.put(key, value.trim());
        }
    }
}