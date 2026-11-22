package com.example.perfumematcher;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.perfumematcher.databinding.ActivityMainBinding;
import com.example.perfumematcher.databinding.RowNoteBinding;
import com.example.perfumematcher.databinding.SheetFiltersBinding;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.chip.Chip;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.Query;
import com.google.firebase.database.ValueEventListener;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** המסך הראשי: מוריד את הבשמים מ-Firebase, מציג את התוצאות, ופותח חלונית סינון. */
public class MainActivity extends AppCompatActivity {
    private static final int PAGE = 3000;     // כמה בשמים מורידים בכל בקשה
    private static final int MAX_SHOWN = 200;

    // תווים מוכנים ללחיצה (תווית בעברית = המונח באנגלית כפי שמופיע בנתונים)
    private static final String QUICK = "וניל=vanilla,ורד=rose,עוד=oud,ענבר=amber,מוסק=musk,לבנדר=lavender,"
            + "ברגמוט=bergamot,סנדל=sandalwood,יסמין=jasmine,קפה=coffee,פטצולי=patchouli,קינמון=cinnamon,"
            + "תפוז=orange,עור=leather";
    // מילון עברית -> אנגלית להקלדה בעברית
    private static final String HEBREW = QUICK + ",לימון=lemon,הל=cardamom,פלפל=pepper,טבק=tobacco,תפוח=apple,"
            + "אגס=pear,אפרסק=peach,קוקוס=coconut,דובדבן=cherry,תות=strawberry,פטל=raspberry,מנטה=mint,"
            + "אירוס=iris,ליים=lime,אשכולית=grapefruit,מנדרינה=mandarin,קרמל=caramel,דבש=honey,שקד=almond,"
            + "זעפרן=saffron,גרניום=geranium,גינגר=ginger,שוקולד=chocolate,ארז=cedar,סחלב=orchid,שושן=lily,"
            + "מלח=salt,עץ=wood,פרחוני=floral,הדרים=citrus,ים=marine,אקליפטוס=eucalyptus,אורן=pine";

    private ActivityMainBinding b;
    private SheetFiltersBinding sheet;
    private BottomSheetDialog sheetDialog;
    private boolean syncing = false;

    private final List<Perfume> all = new ArrayList<>();
    private final Set<String> favs = new HashSet<>();
    private PerfumeAdapter adapter;

    // ----- מצב הסינון -----
    private final Set<Integer> seasons = new TreeSet<>();
    private int time = 0;                                  // 0 הכל, 1 בוקר, 2 ערב
    private final Set<String> genders = new HashSet<>();   // men / women / unisex
    private final List<String> notes = new ArrayList<>();  // לפי עדיפות: הראשון הכי חשוב
    private boolean onlyFavs = false;
    private final Set<String> brands = new LinkedHashSet<>(); // בתי בישום שנבחרו
    private String query = "";                              // חיפוש חופשי לפי שם/מותג
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ----- חיפוש תווים -----
    private final List<String> vocab = new ArrayList<>();  // התווים שקיימים במסד, מהנפוץ לנדיר
    private final Map<String, String> heToEn = new LinkedHashMap<>();
    private final Map<String, String> enToHe = new HashMap<>();
    private final List<String> brandList = new ArrayList<>();            // מותגים, מהנפוץ לנדיר
    private final Map<String, Integer> brandCount = new HashMap<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        PerfumeApp.fitInsets(b.getRoot());

        for (String pair : HEBREW.split(",")) {
            String[] kv = pair.split("=");
            heToEn.put(kv[0], kv[1]);
            enToHe.put(kv[1], kv[0]);
        }

        adapter = new PerfumeAdapter(favs, this::openDetails, this::toggleFavorite);
        b.rvResults.setLayoutManager(new LinearLayoutManager(this));
        b.rvResults.setAdapter(adapter);

        // בהתחלה אין שום סינון פעיל

        // חיפוש חופשי: שם בושם (מדויק או חלקי) או מותג
        b.etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                handler.removeCallbacks(searchRun);
                handler.postDelayed(searchRun, 200);
            }
        });
        b.etSearch.setOnEditorActionListener((v, actionId, e) -> {
            hideKeyboard(b.etSearch);
            return true;
        });

        b.btnFavs.setOnClickListener(v -> startActivity(new Intent(this, FavoritesActivity.class)));
        b.btnFilter.setOnClickListener(v -> showFilters());
        b.btnReset.setOnClickListener(v -> resetAll());
        b.btnRetry.setOnClickListener(v -> loadData());

        listenToFavorites();
        loadData();
    }

    // ================= סינון ודירוג =================

    private final Runnable searchRun = this::refresh;

    private void refresh() {
        if (all.isEmpty()) return;

        // בחיפוש טקסט מציגים את הבושם גם אם הוא לא מתאים לעונה/שעה הנוכחית
        String q = Perfume.norm(query);
        boolean searching = !q.isEmpty();
        Set<Integer> useSeasons = searching ? Collections.<Integer>emptySet() : seasons;
        int useTime = searching ? 0 : time;

        List<Perfume> out = new ArrayList<>();
        for (Perfume p : all) {
            if (onlyFavs && !favs.contains(p.id)) continue;
            if (!brands.isEmpty() && !brands.contains(p.brand)) continue;
            p.sRank = 0;
            if (searching) {
                p.sRank = p.searchRank(q);
                if (p.sRank < 0) continue;
            }
            double s = p.score(useSeasons, useTime, genders, notes);
            if (s >= 0) {
                p.match = s;
                p.noteRank = p.noteProfile(notes);
                out.add(p);
            }
        }
        // 1) לפי עדיפות התווים: קודם הבשמים שהתו הראשון בולט בהם, אחר כך השני וכו'
        // 2) בין שווים - התאמה לעונה/שעה, ואז הכי פופולרי (לפי מספר הדירוגים)
        Collections.sort(out, (x, y) -> {
            if (x.sRank != y.sRank) return Integer.compare(y.sRank, x.sRank);   // שם מדויק קודם
            for (int i = 0; i < x.noteRank.length; i++) {
                int c = Double.compare(y.noteRank[i], x.noteRank[i]);
                if (c != 0) return c;
            }
            if (x.match != y.match) return Double.compare(y.match, x.match);
            return Integer.compare(y.ratingCount, x.ratingCount);
        });

        int total = out.size();
        adapter.setItems(total > MAX_SHOWN ? new ArrayList<>(out.subList(0, MAX_SHOWN)) : out);
        b.rvResults.scrollToPosition(0);
        b.tvCount.setText(total == 0 ? "לא נמצאו בשמים מתאימים - נסו להסיר מסנן"
                : total + " בשמים" + (total > MAX_SHOWN ? " (מוצגים " + MAX_SHOWN + " הראשונים)" : ""));

        updateActiveChips();
        if (sheet != null) {
            updateNotesUi();
            updateBrandUi();
            sheet.btnShow.setText(total == 0 ? "אין בשמים מתאימים" : "הצג " + total + " בשמים");
        }
    }

    /** הצ'יפים שמתחת לכפתור הסינון: כל סינון פעיל, ואפשר להסיר אותו בלחיצה על ה-X. */
    private void updateActiveChips() {
        b.chipGroupActive.removeAllViews();
        boolean searching = !query.isEmpty();   // בחיפוש טקסט עונה/שעה לא משפיעות
        if (!searching) {
            for (int s : seasons) addActive("עונה: " + Perfume.SEASONS[s], () -> seasons.remove(s));
        }
        for (String br : brands) addActive("מותג: " + br, () -> brands.remove(br));
        if (!searching && time != 0) addActive(time == 1 ? "בוקר" : "ערב", () -> time = 0);
        for (String g : new String[]{"men", "women", "unisex"}) {
            if (genders.contains(g)) addActive(g.equals("men") ? "גברים" : g.equals("women") ? "נשים" : "יוניסקס",
                    () -> genders.remove(g));
        }
        if (onlyFavs) addActive("מועדפים", () -> onlyFavs = false);
        for (int i = 0; i < notes.size(); i++) {
            int idx = i;
            String text = notes.size() > 1 ? (i + 1) + " · " + label(notes.get(i)) : label(notes.get(i));
            addActive(text, () -> notes.remove(idx));
        }

        int n = b.chipGroupActive.getChildCount();
        b.scrollActive.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        b.btnReset.setVisibility(n == 0 ? View.GONE : View.VISIBLE);
        b.btnFilter.setText(n == 0 ? "סינון" : "סינון (" + n + ")");
    }

    private void addActive(String text, Runnable remove) {
        Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_active, b.chipGroupActive, false);
        c.setText(text);
        c.setOnCloseIconClickListener(v -> {
            remove.run();
            syncChips();
            refresh();
        });
        b.chipGroupActive.addView(c);
    }

    private void resetAll() {
        seasons.clear();
        time = 0;
        genders.clear();
        notes.clear();
        brands.clear();
        onlyFavs = false;
        b.etSearch.setText("");
        query = "";
        syncChips();
        refresh();
    }

    private String label(String term) {
        String he = enToHe.get(term);
        return he == null ? term : term + " · " + he;
    }

    // ================= חלונית הסינון =================

    private void showFilters() {
        if (sheetDialog == null) {
            sheet = SheetFiltersBinding.inflate(getLayoutInflater());
            int height = (int) (getResources().getDisplayMetrics().heightPixels * 0.88);
            sheet.getRoot().setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height));
            sheetDialog = new BottomSheetDialog(this);
            sheetDialog.setContentView(sheet.getRoot());
            sheetDialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
            sheetDialog.getBehavior().setSkipCollapsed(true);
            sheetDialog.setOnDismissListener(d -> hideKeyboard(sheet.etNoteSearch));
            setupSheet();
        }
        syncChips();
        refresh();
        sheetDialog.show();
    }

    private void setupSheet() {
        // תווים מוכנים: לחיצה מוסיפה לרשימה
        for (String pair : QUICK.split(",")) {
            String[] kv = pair.split("=");
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_assist, sheet.chipGroupQuick, false);
            c.setText(kv[0]);
            c.setOnClickListener(v -> addNote(kv[1]));
            sheet.chipGroupQuick.addView(c);
        }

        // חיפוש תווים: מציג הצעות מתוך התווים שקיימים במסד (בלי לחשב את כל הרשימה בזמן ההקלדה)
        sheet.etNoteSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { showSuggestions(s.toString()); }
        });

        // חיפוש מותג: הצעות מתוך בתי הבישום שקיימים במסד
        sheet.etBrandSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { showBrandSuggestions(s.toString()); }
        });

        // כל הצ'יפים של הסינון
        Chip[] filterChips = {sheet.chipSpring, sheet.chipSummer, sheet.chipAutumn, sheet.chipWinter,
                sheet.chipDay, sheet.chipNight, sheet.chipMen, sheet.chipWomen, sheet.chipUnisex,
                sheet.chipFav};
        for (Chip c : filterChips) {
            c.setOnCheckedChangeListener((v, checked) -> {
                if (syncing) return;
                readChips();
                refresh();
            });
        }
        sheet.btnResetSheet.setOnClickListener(v -> resetAll());
        sheet.btnShow.setOnClickListener(v -> sheetDialog.dismiss());
    }

    /** מעתיק את הבחירות מהצ'יפים למשתנים. */
    private void readChips() {
        seasons.clear();
        if (sheet.chipSpring.isChecked()) seasons.add(0);
        if (sheet.chipSummer.isChecked()) seasons.add(1);
        if (sheet.chipAutumn.isChecked()) seasons.add(2);
        if (sheet.chipWinter.isChecked()) seasons.add(3);
        time = sheet.chipDay.isChecked() ? 1 : sheet.chipNight.isChecked() ? 2 : 0;
        genders.clear();
        if (sheet.chipMen.isChecked()) genders.add("men");
        if (sheet.chipWomen.isChecked()) genders.add("women");
        if (sheet.chipUnisex.isChecked()) genders.add("unisex");
        onlyFavs = sheet.chipFav.isChecked();
    }

    /** מעתיק את המשתנים לצ'יפים (אחרי איפוס או הסרה מהסרגל העליון). */
    private void syncChips() {
        if (sheet == null) return;
        syncing = true;
        sheet.chipSpring.setChecked(seasons.contains(0));
        sheet.chipSummer.setChecked(seasons.contains(1));
        sheet.chipAutumn.setChecked(seasons.contains(2));
        sheet.chipWinter.setChecked(seasons.contains(3));
        sheet.chipDay.setChecked(time == 1);
        sheet.chipNight.setChecked(time == 2);
        sheet.chipMen.setChecked(genders.contains("men"));
        sheet.chipWomen.setChecked(genders.contains("women"));
        sheet.chipUnisex.setChecked(genders.contains("unisex"));
        sheet.chipFav.setChecked(onlyFavs);
        syncing = false;
    }

    private void showSuggestions(String raw) {
        sheet.llSuggestions.removeAllViews();
        String q = raw.trim().toLowerCase(Locale.ROOT).replace("'", "");
        if (q.isEmpty()) return;

        List<String> found = new ArrayList<>();
        if (q.charAt(0) >= '\u0590' && q.charAt(0) <= '\u05FF') {      // הקלדה בעברית
            for (Map.Entry<String, String> e : heToEn.entrySet()) {
                if (e.getKey().startsWith(q) && found.size() < 5) found.add(e.getValue());
            }
        } else {                                                        // הקלדה באנגלית
            for (String v : vocab) {
                if (v.startsWith(q) || v.contains(" " + q)) found.add(v);
                if (found.size() >= 5) break;
            }
        }
        for (String term : found) {
            TextView row = (TextView) getLayoutInflater().inflate(R.layout.row_suggestion, sheet.llSuggestions, false);
            row.setText(label(term));
            row.setOnClickListener(v -> addNote(term));
            sheet.llSuggestions.addView(row);
        }
        if (found.isEmpty()) {
            TextView row = (TextView) getLayoutInflater().inflate(R.layout.row_suggestion, sheet.llSuggestions, false);
            row.setText("לא נמצא תו כזה");
            row.setTextColor(getColor(R.color.text_secondary));
            sheet.llSuggestions.addView(row);
        }
    }

    private void showBrandSuggestions(String raw) {
        sheet.llBrandSuggestions.removeAllViews();
        String q = Perfume.norm(raw);
        if (q.isEmpty()) return;

        List<String> starts = new ArrayList<>(), contains = new ArrayList<>();
        for (String br : brandList) {
            if (brands.contains(br)) continue;
            String n = Perfume.norm(br);
            if (n.startsWith(q)) starts.add(br);
            else if (n.contains(q)) contains.add(br);
            if (starts.size() >= 6) break;
        }
        starts.addAll(contains);
        if (starts.size() > 6) starts.subList(6, starts.size()).clear();

        for (String br : starts) {
            TextView row = (TextView) getLayoutInflater().inflate(R.layout.row_suggestion, sheet.llBrandSuggestions, false);
            Integer n = brandCount.get(br);
            row.setText(br + (n == null ? "" : "  ·  " + n + " בשמים"));
            row.setOnClickListener(v -> {
                brands.add(br);
                sheet.etBrandSearch.setText("");
                refresh();
            });
            sheet.llBrandSuggestions.addView(row);
        }
        if (starts.isEmpty()) {
            TextView row = (TextView) getLayoutInflater().inflate(R.layout.row_suggestion, sheet.llBrandSuggestions, false);
            row.setText("לא נמצא מותג כזה");
            row.setTextColor(getColor(R.color.text_secondary));
            sheet.llBrandSuggestions.addView(row);
        }
    }

    /** המותגים שנבחרו, כצ'יפים שאפשר להסיר. */
    private void updateBrandUi() {
        sheet.chipGroupBrands.removeAllViews();
        for (String br : brands) {
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_active, sheet.chipGroupBrands, false);
            c.setText(br);
            c.setOnCloseIconClickListener(v -> {
                brands.remove(br);
                refresh();
            });
            sheet.chipGroupBrands.addView(c);
        }
    }

    private void addNote(String term) {
        if (!notes.contains(term)) notes.add(term);
        sheet.etNoteSearch.setText("");   // מנקה גם את ההצעות
        refresh();
    }

    /** הרשימה "הסדר שלכם": התו הראשון הכי חשוב, עם חיצים לשינוי עדיפות. */
    private void updateNotesUi() {
        sheet.llNotes.removeAllViews();
        sheet.tvNotesHint.setVisibility(notes.isEmpty() ? View.GONE : View.VISIBLE);

        for (int i = 0; i < notes.size(); i++) {
            int idx = i;
            RowNoteBinding r = RowNoteBinding.inflate(getLayoutInflater(), sheet.llNotes, false);
            r.tvIndex.setText(String.valueOf(i + 1));
            r.tvNote.setText(label(notes.get(i)));
            r.btnUp.setEnabled(i > 0);
            r.btnUp.setAlpha(i > 0 ? 1f : 0.25f);
            r.btnDown.setEnabled(i < notes.size() - 1);
            r.btnDown.setAlpha(i < notes.size() - 1 ? 1f : 0.25f);
            r.btnUp.setOnClickListener(v -> {
                Collections.swap(notes, idx, idx - 1);
                refresh();
            });
            r.btnDown.setOnClickListener(v -> {
                Collections.swap(notes, idx, idx + 1);
                refresh();
            });
            r.btnRemove.setOnClickListener(v -> {
                notes.remove(idx);
                refresh();
            });
            sheet.llNotes.addView(r.getRoot());
        }
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    /** אוסף את כל התווים שקיימים במסד (עם ספירה) כדי להציע אותם בחיפוש. */
    private void buildVocab() {
        List<Perfume> snapshot = new ArrayList<>(all);
        new Thread(() -> {
            Map<String, Integer> count = new HashMap<>();
            Map<String, Integer> bCount = new HashMap<>();
            for (Perfume p : snapshot) {
                bCount.merge(p.brand, 1, Integer::sum);
                p.prepareSearch();
                for (String part : (p.top + "," + p.middle + "," + p.base).toLowerCase(Locale.ROOT).split(",")) {
                    String note = part.trim();
                    if (note.length() < 3) continue;
                    count.merge(note, 1, Integer::sum);
                    if (note.contains(" ") || note.contains("-")) {
                        for (String w : note.split("[ -]")) if (w.length() >= 3) count.merge(w, 1, Integer::sum);
                    }
                }
                for (String a : p.accords) count.merge(a, 1, Integer::sum);
            }
            List<String> keys = new ArrayList<>();
            for (Map.Entry<String, Integer> e : count.entrySet()) if (e.getValue() >= 8) keys.add(e.getKey());
            Collections.sort(keys, (x, y) -> count.get(y) - count.get(x));
            List<String> bKeys = new ArrayList<>(bCount.keySet());
            Collections.sort(bKeys, (x, y) -> bCount.get(y) - bCount.get(x));
            runOnUiThread(() -> {
                brandList.clear();
                brandList.addAll(bKeys);
                brandCount.clear();
                brandCount.putAll(bCount);
                vocab.clear();
                vocab.addAll(keys);
            });
        }).start();
    }

    // ================= מועדפים (קריאה וכתיבה ל-Firebase) =================

    private void listenToFavorites() {
        PerfumeApp.favorites(this).addValueEventListener(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                favs.clear();
                for (DataSnapshot c : snapshot.getChildren()) favs.add(c.getKey());
                if (onlyFavs) refresh();
                else adapter.notifyDataSetChanged();
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) { }
        });
    }

    private void toggleFavorite(Perfume p) {
        DatabaseReference ref = PerfumeApp.favorites(this).child(p.id);
        if (favs.contains(p.id)) ref.removeValue();
        else ref.setValue(true);
    }

    private void openDetails(Perfume p) {
        Intent i = new Intent(this, DetailsActivity.class);
        i.putExtra("perfume", p);
        startActivity(i);
    }

    // ================= טעינת הנתונים =================

    private File cacheFile() {
        return new File(getFilesDir(), "perfumes_v4.bin");
    }

    private void loadData() {
        all.clear();
        b.loadingBox.setVisibility(View.VISIBLE);
        b.progress.setVisibility(View.VISIBLE);
        b.btnRetry.setVisibility(View.GONE);
        b.tvLoading.setText("טוען בשמים...");

        // קודם מנסים את העותק השמור במכשיר (מהיר), ואם אין - מורידים מ-Firebase
        new Thread(() -> {
            List<Perfume> cached = readCache();
            runOnUiThread(() -> {
                if (cached != null) {
                    all.addAll(cached);
                    finishLoading();
                } else {
                    startDownload();
                }
            });
        }).start();
    }

    private void startDownload() {
        FirebaseDatabase db = FirebaseDatabase.getInstance();
        // הבשמים יכולים לשבת בצומת "perfumes" או ישירות בשורש
        db.getReference("perfumes").limitToFirst(1).addListenerForSingleValueEvent(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                loadPage(s.exists() ? db.getReference("perfumes") : db.getReference(), null);
            }

            @Override
            public void onCancelled(@NonNull DatabaseError e) {
                showError(e);
            }
        });
    }

    /** מוריד 3000 בשמים בכל פעם, עד שנגמרים. */
    private void loadPage(DatabaseReference base, String startKey) {
        Query q = startKey == null ? base.orderByKey().limitToFirst(PAGE)
                : base.orderByKey().startAt(startKey).limitToFirst(PAGE + 1);
        q.addListenerForSingleValueEvent(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                String last = null;
                int count = 0;
                for (DataSnapshot c : snapshot.getChildren()) {
                    if (c.getKey() == null || c.getKey().equals(startKey)) continue;
                    count++;
                    last = c.getKey();
                    Perfume p = Perfume.from(c);
                    if (p != null) all.add(p);
                }
                b.tvLoading.setText("טוען בשמים... " + all.size());
                if (count >= PAGE) {
                    loadPage(base, last);
                } else {
                    saveCache();
                    finishLoading();
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError e) {
                showError(e);
            }
        });
    }

    private void finishLoading() {
        if (all.isEmpty()) {
            b.progress.setVisibility(View.GONE);
            b.tvLoading.setText("לא נמצאו בשמים במסד הנתונים");
            b.btnRetry.setVisibility(View.VISIBLE);
            return;
        }
        b.loadingBox.setVisibility(View.GONE);
        PerfumeApp.all = all;   // משתף את הרשימה עם מסך המועדפים ועם "בשמים דומים"
        buildVocab();
        refresh();
    }

    private void showError(DatabaseError e) {
        b.progress.setVisibility(View.GONE);
        b.tvLoading.setText("שגיאה בטעינה: " + e.getMessage()
                + "\nבדקו חיבור לאינטרנט ושחוקי האבטחה ב-Firebase הודבקו (SETUP.md)");
        b.btnRetry.setVisibility(View.VISIBLE);
    }

    @SuppressWarnings("unchecked")
    private List<Perfume> readCache() {
        File f = cacheFile();
        if (!f.exists()) return null;
        try (ObjectInputStream in = new ObjectInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            return (List<Perfume>) in.readObject();
        } catch (Exception e) {
            return null;
        }
    }

    private void saveCache() {
        List<Perfume> copy = new ArrayList<>(all);
        new Thread(() -> {
            try (ObjectOutputStream out = new ObjectOutputStream(
                    new BufferedOutputStream(new FileOutputStream(cacheFile())))) {
                out.writeObject(copy);
            } catch (Exception ignored) {
                cacheFile().delete();
            }
        }).start();
    }
}
