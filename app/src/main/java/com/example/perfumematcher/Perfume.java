package com.example.perfumematcher;

import com.google.firebase.database.DataSnapshot;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** בושם אחד: הנתונים מ-Firebase + חישוב עונות/שעות מתוך האקורדים + בדיקת התאמה לפילטרים. */
public class Perfume implements Serializable {
    private static final long serialVersionUID = 4L;

    public static final String[] SEASONS = {"אביב", "קיץ", "סתיו", "חורף"};

    // אקורד:אביב,קיץ,סתיו,חורף,ערב(+)/בוקר(-)  - כמה האקורד מתאים לכל עונה (0-10)
    private static final String TABLE = "citrus:6,9,2,1,-4;fresh:6,8,3,1,-4;aquatic:4,10,1,0,-4;marine:3,10,1,0,-3;ozonic:5,8,3,1,-3;salty:3,8,2,0,-2;tropical:5,9,1,0,-2;coconut:4,8,2,1,-1;fruity:7,7,4,1,-1;green:9,5,4,1,-3;herbal:7,5,5,2,-3;aromatic:6,4,6,3,-1;lavender:6,4,6,3,0;floral:9,5,4,1,-2;white floral:7,6,4,2,1;yellow floral:8,7,3,1,-2;rose:8,4,6,3,0;powdery:6,2,5,4,0;iris:6,2,6,4,0;violet:7,2,5,3,-1;tea:6,6,4,2,-3;musky:5,4,5,5,1;soft spicy:3,1,7,5,1;warm spicy:1,0,8,8,3;fresh spicy:5,5,4,2,-1;spicy:2,1,7,6,2;woody:4,3,7,5,0;earthy:3,1,9,5,0;mossy:3,1,8,5,0;patchouli:1,0,8,6,2;balsamic:1,0,7,8,2;amber:0,0,7,9,4;vanilla:2,1,7,9,3;sweet:4,2,6,7,2;caramel:1,0,6,8,3;honey:2,1,6,7,3;chocolate:0,0,6,8,3;cacao:0,0,6,8,3;coffee:0,0,7,8,3;almond:2,1,6,7,2;nutty:1,0,7,6,2;cinnamon:0,0,7,9,3;oud:0,0,6,9,5;leather:0,0,8,8,4;smoky:0,0,8,8,4;tobacco:0,0,8,9,5;animalic:1,0,5,6,4;rum:0,0,5,7,4;alcohol:0,0,5,6,4;lactonic:3,2,5,5,0;cherry:5,3,5,4,1;sour:5,5,5,2,-1;metallic:3,3,5,3,0;mineral:4,5,5,2,-1;camphor:4,3,5,3,0;terpenic:5,3,6,4,-1;conifer:3,2,7,4,-1;beeswax:3,1,6,5,0;aldehydic:5,3,5,3,0;tuberose:6,6,4,2,2;anis:2,0,7,6,2;whiskey:0,0,5,7,4;champagne:3,5,3,3,1;cannabis:3,3,6,3,1;wine:1,0,6,6,3;vodka:2,3,3,3,2;coca-cola:2,5,3,2,0;soapy:5,4,3,2,-2;sand:3,6,3,1,-1;savory:2,1,6,5,1;bitter:3,2,5,4,0;creamy:4,2,5,6,1;gourmand:1,0,6,8,3;oriental:0,0,7,9,4";
    private static final double[] WEIGHTS = {1.0, 0.85, 0.7, 0.55, 0.4};
    private static final Map<String, int[]> ACCORDS = new HashMap<>();

    static {
        for (String row : TABLE.split(";")) {
            String[] kv = row.split(":");
            String[] v = kv[1].split(",");
            int[] n = new int[5];
            for (int i = 0; i < 5; i++) n[i] = Integer.parseInt(v[i].trim());
            ACCORDS.put(kv[0].trim(), n);
        }
    }

    public final String id, name, brand, gender, country, top, middle, base, url;
    public final int year, ratingCount;
    public final double rating;
    public final ArrayList<String> accords = new ArrayList<>();
    public final float[] season = new float[4]; // 0-10 לכל עונה
    public float night;                          // שלילי = בוקר, חיובי = ערב
    private final String wAcc, wTop, wMid, wBase; // התווים בטקסט לחיפוש מהיר (לפי איזור בפירמידה)
    public transient int sRank;                  // התאמה לחיפוש טקסט: 4 שם מדויק ... 1 מכיל
    private transient String nameKey;
    public transient int sim;                    // כמה דומה לבושם שפתוח (בשמים דומים)
    public transient double match;               // ציון זמני (עונה/שעה) לשבירת שוויון
    public transient double[] noteRank = new double[0]; // בולטות התווים לפי עדיפות, למיון

    private Perfume(String id, DataSnapshot s) {
        this.id = id;
        name = pretty(get(s, "Perfume"));
        brand = pretty(get(s, "Brand"));
        country = get(s, "Country");
        String u = get(s, "url");
        if (u.isEmpty()) u = get(s, "URL");
        if (u.isEmpty()) u = get(s, "Url");
        url = u;
        String g = get(s, "Gender").toLowerCase(Locale.ROOT);
        gender = g.contains("women") ? "women" : g.contains("men") ? "men" : "unisex";
        year = (int) num(get(s, "Year"));
        ratingCount = (int) num(get(s, "Rating Count"));
        rating = num(get(s, "Rating Value"));

        String t = get(s, "Top"), m = get(s, "Middle"), b = get(s, "Base");
        top = nice(t);
        middle = nice(m);
        base = nice(b);
        for (int i = 1; i <= 5; i++) {
            String a = get(s, "mainaccord" + i).toLowerCase(Locale.ROOT);
            if (!a.isEmpty()) accords.add(a);
        }
        wAcc = pad(String.join(" ", accords));
        wTop = pad(t);
        wMid = pad(m);
        wBase = pad(b);

        // פרופיל עונות: ממוצע משוקלל של האקורדים (הראשון הכי חשוב)
        double[] sum = new double[5];
        double w = 0;
        for (int i = 0; i < accords.size() && i < WEIGHTS.length; i++) {
            int[] row = ACCORDS.get(accords.get(i));
            if (row == null) continue;
            for (int k = 0; k < 5; k++) sum[k] += WEIGHTS[i] * row[k];
            w += WEIGHTS[i];
        }
        for (int k = 0; k < 4; k++) season[k] = w == 0 ? 4f : (float) (sum[k] / w);
        night = w == 0 ? 0 : (float) (sum[4] / w);
    }

    /** מחזיר null אם אין שם לבושם (שורה לא תקינה). */
    public static Perfume from(DataSnapshot s) {
        if (s.getKey() == null || get(s, "Perfume").isEmpty()) return null;
        return new Perfume(s.getKey(), s);
    }

    /**
     * בודק אם הבושם מתאים לפילטרים. מחזיר -1 אם לא, אחרת ציון התאמה לעונה/שעה (גבוה = מתאים יותר).
     * הבושם חייב להכיל את כל התווים שנבחרו - כל תו שמוסיפים מצמצם את התוצאות.
     * סדר התוצאות לפי התווים נקבע ב-noteProfile (עדיפות לפי הסדר), והציון הזה משמש רק לשבירת שוויון.
     */
    public double score(Set<Integer> seasons, int time, Set<String> genders, List<String> notes) {
        if (!genders.isEmpty()) {
            boolean ok = false;
            for (String g : genders) if (g.equals(gender) || gender.equals("unisex")) ok = true;
            if (!ok) return -1;
        }
        for (String n : notes) if (noteWeight(n) == 0) return -1;

        double sum = 0, weights = 0;
        if (!seasons.isEmpty()) {
            float best = 0;
            for (int s : seasons) best = Math.max(best, season[s]);
            if (best < 5) return -1;
            sum += 0.6 * (best / 10);
            weights += 0.6;
        }
        if (time != 0) {
            double fit = 0.5 + (time == 2 ? night : -night) / 8.0;
            fit = Math.max(0, Math.min(1, fit));
            if (fit < 0.45) return -1;
            sum += 0.4 * fit;
            weights += 0.4;
        }
        return weights == 0 ? 0 : sum / weights;
    }

    /**
     * כמה כל תו בולט בבושם, לפי סדר העדיפות של המשתמש (התו הראשון ברשימה הוא הראשון במערך).
     * משמש למיון: קודם הבשמים שהתו הראשון בולט בהם, ובין שווים - השני, וכן הלאה.
     */
    public double[] noteProfile(List<String> notes) {
        double[] r = new double[notes.size()];
        for (int i = 0; i < r.length; i++) r[i] = noteWeight(notes.get(i));
        return r;
    }

    /** כמה התו בולט בבושם: אקורד מרכזי (1) > בסיס > לב > ראש. 0 = אין. */
    private double noteWeight(String t) {
        String a = " " + t + " ", p = " " + t + "s ";
        if (wAcc.contains(a) || wAcc.contains(p)) return 1;
        if (wBase.contains(a) || wBase.contains(p)) return 0.9;
        if (wMid.contains(a) || wMid.contains(p)) return 0.8;
        if (wTop.contains(a) || wTop.contains(p)) return 0.65;
        return 0;
    }

    /** כמה בושם אחר דומה לזה: כל אקורד משותף = 3 נקודות, כל תו משותף = נקודה. */
    public int similarity(Perfume o) {
        int score = 0;
        for (String a : accords) if (o.accords.contains(a)) score += 3;
        String theirs = o.wTop + o.wMid + o.wBase;
        for (String w : (wTop + wMid + wBase).trim().split(" +")) {
            if (w.length() > 2 && theirs.contains(" " + w + " ")) score++;
        }
        return score;
    }

    /** מנרמל טקסט לחיפוש: אותיות קטנות, בלי ניקוד/מקפים/סימנים, רווחים בודדים. מהיר (בלי regex). */
    public static String norm(String s) {
        boolean plain = true;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) > 127) { plain = false; break; }
        if (!plain) {   // מוריד ניקוד מאותיות כמו é (רק כשצריך)
            s = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD);
        }
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.getType(c) == Character.NON_SPACING_MARK) continue;
            if (Character.isLetterOrDigit(c)) {
                sb.append(Character.toLowerCase(c));
                space = false;
            } else if (!space) {
                sb.append(' ');
                space = true;
            }
        }
        int n = sb.length();
        if (n > 0 && sb.charAt(n - 1) == ' ') sb.setLength(n - 1);
        return sb.toString();
    }

    /** מכין מראש את הטקסט לחיפוש (נקרא ברקע אחרי הטעינה כדי שההקלדה תהיה מהירה). */
    public void prepareSearch() {
        if (nameKey == null) nameKey = norm(name);
    }

    /**
     * התאמה לטקסט חיפוש (כבר מנורמל) לפי שם הבושם בלבד. -1 = לא מתאים.
     * 4 = שם מדויק, 3 = השם מתחיל בטקסט, 2 = השם מכיל את הטקסט, 1 = כל המילים קיימות בשם.
     */
    public int searchRank(String q) {
        String key = nameKey;
        if (key == null) {
            key = norm(name);
            nameKey = key;
        }
        if (key.equals(q)) return 4;
        if (key.startsWith(q)) return 3;
        if (key.contains(q)) return 2;
        int from = 0;
        while (from < q.length()) {
            int sp = q.indexOf(' ', from);
            String token = sp < 0 ? q.substring(from) : q.substring(from, sp);
            if (!token.isEmpty() && !key.contains(token)) return -1;
            if (sp < 0) break;
            from = sp + 1;
        }
        return 1;
    }

    private static String pad(String s) {
        return " " + s.toLowerCase(Locale.ROOT).replace(',', ' ').replace('-', ' ') + " ";
    }

    /** קישור ישיר לעמוד ב-Fragrantica אם קיים בנתונים, אחרת חיפוש בגוגל באתר. */
    public String fragranticaUrl() {
        if (url.startsWith("http")) return url;
        String q = brand + " " + name + " site:fragrantica.com";
        return "https://www.google.com/search?q=" + android.net.Uri.encode(q);
    }

    public String genderHe() {
        return gender.equals("men") ? "גברים" : gender.equals("women") ? "נשים" : "יוניסקס";
    }

    public String timeText() {
        return night >= 1.5f ? "ערב" : night <= -1.5f ? "בוקר" : "כל היום";
    }

    /** למשל: "קיץ · אביב · ערב" */
    public String summary() {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < 4; i++) if (season[i] >= 6f) parts.add(SEASONS[i]);
        if (parts.isEmpty()) parts.add("כל השנה");
        parts.add(timeText());
        return String.join(" · ", parts);
    }

    public String accordsText(int max) {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < accords.size() && i < max; i++) parts.add(cap(accords.get(i)));
        return String.join(" · ", parts);
    }

    // ---------- עזרים ----------

    private static String get(DataSnapshot s, String key) {
        Object v = s.child(key).getValue();
        return v == null ? "" : String.valueOf(v).trim();
    }

    private static double num(String s) {
        try {
            return Double.parseDouble(s.replace(',', '.'));
        } catch (Exception e) {
            return 0;
        }
    }

    public static String cap(String s) {
        StringBuilder sb = new StringBuilder();
        for (String w : s.split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
    }

    /** "christian-dior" -> "Christian Dior" */
    private static String pretty(String s) {
        if (s.indexOf(' ') < 0) s = s.replace('-', ' ');
        return s.equals(s.toLowerCase(Locale.ROOT)) ? cap(s) : s;
    }

    /** "bergamot, lemon" -> "Bergamot, Lemon" */
    private static String nice(String raw) {
        List<String> out = new ArrayList<>();
        for (String p : raw.split(",")) if (!p.trim().isEmpty()) out.add(cap(p.trim()));
        return out.isEmpty() ? "-" : String.join(", ", out);
    }
}
