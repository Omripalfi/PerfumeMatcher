package com.example.perfumematcher;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;
import android.widget.Toast;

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
import java.text.Normalizer;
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

/** המסך הראשי: טוען בשמים מ-Firebase, חיפוש וסינון פשוטים (כן/לא), ושמירה מ-ScentRev ל-api_cache. */
public class MainActivity extends AppCompatActivity {
    private static final int PAGE = 3000;
    private static final int MAX_SHOWN = 200;

    private static final String QUICK = "וניל=vanilla,ורד=rose,עוד=oud,ענבר=amber,מוסק=musk,לבנדר=lavender,"
            + "ברגמוט=bergamot,סנדל=sandalwood,יסמין=jasmine,קפה=coffee,פטצולי=patchouli,קינמון=cinnamon,"
            + "תפוז=orange,עור=leather";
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

    // מונע כפילויות ועוקב אחרי בשמים שהגיעו מ-ScentRev כדי שיופיעו מיד
    private final Set<String> knownIds = new HashSet<>();
    private final Set<String> knownNames = new HashSet<>();
    private final Map<String, String> knownNameToId = new HashMap<>();
    private final Set<String> apiIds = new HashSet<>();
    private final Set<String> justAddedIds = new HashSet<>();
    private String lastApiQuery = "";
    private final Object cacheLock = new Object();
    private boolean apiCacheListening = false;

    // ----- מצב הסינון -----
    private final Set<Integer> seasons = new TreeSet<>();
    private int time = 0;
    private final Set<String> genders = new HashSet<>();
    private final List<String> notes = new ArrayList<>();
    private boolean onlyFavs = false;
    private final Set<String> brands = new LinkedHashSet<>();
    private String query = "";
    private final Handler handler = new Handler(Looper.getMainLooper());

    // ----- חיפוש תווים -----
    private final List<String> vocab = new ArrayList<>();
    private final Map<String, String> heToEn = new LinkedHashMap<>();
    private final Map<String, String> enToHe = new HashMap<>();
    private final List<String> brandList = new ArrayList<>();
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

        b.etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) {
                query = s.toString().trim();
                if (!cleanText(query).equals(lastApiQuery)) {
                    justAddedIds.clear();
                    lastApiQuery = "";
                }
                handler.removeCallbacks(searchRun);
                handler.postDelayed(searchRun, 200);
            }
        });

        // לחיצה על "חפש" במקלדת: אם לא נמצא מקומית - מחפש ב-ScentRev
        b.etSearch.setOnEditorActionListener((v, actionId, e) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                hideKeyboard(b.etSearch);
                handler.removeCallbacks(searchRun);
                int count = refresh();
                if (count == 0 && !query.isEmpty()) searchInApi();
                return true;
            }
            return false;
        });

        b.btnSearchApi.setOnClickListener(v -> {
            hideKeyboard(b.etSearch);
            searchInApi();
        });
        b.btnFavs.setOnClickListener(v -> startActivity(new Intent(this, FavoritesActivity.class)));
        b.btnFilter.setOnClickListener(v -> showFilters());
        b.btnReset.setOnClickListener(v -> resetAll());
        b.btnRetry.setOnClickListener(v -> loadData());

        listenToFavorites();
        loadData();
    }

    // ================= סינון וחיפוש פשוטים (כן/לא) =================

    private final Runnable searchRun = this::refresh;

    private int refresh() {
        if (all.isEmpty()) return 0;

        String q = Perfume.norm(query);
        boolean searching = !q.isEmpty();
        boolean hasJustAdded = searching && !justAddedIds.isEmpty()
                && cleanText(query).equals(lastApiQuery);
        Set<Integer> useSeasons = searching ? Collections.<Integer>emptySet() : seasons;
        int useTime = searching ? 0 : time;

        List<Perfume> out = new ArrayList<>();
        for (Perfume p : all) {
            boolean isJustAdded = hasJustAdded && justAddedIds.contains(p.id);
            if (!isJustAdded) {
                if (onlyFavs && !favs.contains(p.id)) continue;
                if (!brands.isEmpty() && !brands.contains(p.brand)) continue;
                if (searching) {
                    boolean found = p.matchesSearch(q);
                    // גיבוי פשוט לבשמים מה-API: בודק אם המילים מופיעות במותג + שם (בלי ניקוד כמו é)
                    if (!found && isApiPerfume(p)) {
                        found = matchesBrandAndName(p, query);
                    }
                    if (!found) continue;
                }
                if (!p.matchesFilters(useSeasons, useTime, genders, notes)) continue;
            }
            out.add(p);
        }

        // מיון פשוט: בשמים שזה עתה נוספו מ-ScentRev ראשונים, ואז לפי כמות דירוגים
        Collections.sort(out, (x, y) -> {
            if (hasJustAdded) {
                boolean xNew = justAddedIds.contains(x.id);
                boolean yNew = justAddedIds.contains(y.id);
                if (xNew != yNew) return xNew ? -1 : 1;
            }
            return Integer.compare(y.ratingCount, x.ratingCount);
        });

        int total = out.size();
        adapter.setItems(total > MAX_SHOWN ? new ArrayList<>(out.subList(0, MAX_SHOWN)) : out);
        b.rvResults.scrollToPosition(0);
        b.tvCount.setText(total == 0 ? "לא נמצאו בשמים מתאימים"
                : total + " בשמים" + (total > MAX_SHOWN ? " (מוצגים " + MAX_SHOWN + " הראשונים)" : ""));

        // מראה את כפתור ה-ScentRev כשכותבים שם בחיפוש
        b.btnSearchApi.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);

        updateActiveChips();
        if (sheet != null) {
            updateNotesUi();
            updateBrandUi();
            sheet.btnShow.setText(total == 0 ? "אין בשמים מתאימים" : "הצג " + total + " בשמים");
        }
        return total;
    }

    private boolean isApiPerfume(Perfume p) {
        return p.id != null && (apiIds.contains(p.id) || p.id.startsWith("sr_"));
    }

    /** מנקה אותיות מיוחדות (כמו é -> e) וסימני פיסוק כדי לשפר חיפוש מותג + שם */
    private static String cleanText(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
        return n.replaceAll("[^a-z0-9\\u0590-\\u05ff]+", " ").trim();
    }

    /** בדיקה פשוטה (כן/לא) אם כל המילים שהוקלדו נמצאות במותג או בשם הבושם */
    private boolean matchesBrandAndName(Perfume p, String rawQuery) {
        String cq = cleanText(rawQuery);
        if (cq.isEmpty()) return false;
        String full = (cleanText(p.brand) + " " + cleanText(p.name)).trim();
        for (String token : cq.split(" ")) {
            if (!token.isEmpty() && !full.contains(token)) return false;
        }
        return true;
    }

    private void updateActiveChips() {
        b.chipGroupActive.removeAllViews();
        boolean searching = !query.isEmpty();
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
            addActive(label(notes.get(i)), () -> notes.remove(idx));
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
        justAddedIds.clear();
        lastApiQuery = "";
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
        for (String pair : QUICK.split(",")) {
            String[] kv = pair.split("=");
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_assist, sheet.chipGroupQuick, false);
            c.setText(kv[0]);
            c.setOnClickListener(v -> addNote(kv[1]));
            sheet.chipGroupQuick.addView(c);
        }
        sheet.etNoteSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { showSuggestions(s.toString()); }
        });
        sheet.etBrandSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int c, int d) { }
            @Override public void afterTextChanged(Editable s) { showBrandSuggestions(s.toString()); }
        });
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
        if (q.charAt(0) >= '\u0590' && q.charAt(0) <= '\u05FF') {
            for (Map.Entry<String, String> e : heToEn.entrySet()) {
                if (e.getKey().startsWith(q) && found.size() < 5) found.add(e.getValue());
            }
        } else {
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
        sheet.etNoteSearch.setText("");
        refresh();
    }

    private void updateNotesUi() {
        sheet.llNotes.removeAllViews();
        sheet.tvNotesHint.setVisibility(View.GONE);

        for (int i = 0; i < notes.size(); i++) {
            int idx = i;
            RowNoteBinding r = RowNoteBinding.inflate(getLayoutInflater(), sheet.llNotes, false);
            r.tvIndex.setText(String.valueOf(i + 1));
            r.tvNote.setText(label(notes.get(i)));
            r.btnUp.setVisibility(View.GONE);
            r.btnDown.setVisibility(View.GONE);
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

    // ================= מועדפים =================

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

    // ================= טעינת הנתונים מ-Firebase וממטמון מקומי =================

    private File cacheFile() {
        return new File(getFilesDir(), "perfumes_v5.bin");
    }

    private void loadData() {
        all.clear();
        b.loadingBox.setVisibility(View.VISIBLE);
        b.progress.setVisibility(View.VISIBLE);
        b.btnRetry.setVisibility(View.GONE);
        b.tvLoading.setText("טוען בשמים...");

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
        indexExisting();
        PerfumeApp.all = all;
        buildVocab();
        refresh();
        listenToApiCache();
    }

    private void showError(DatabaseError e) {
        b.progress.setVisibility(View.GONE);
        b.tvLoading.setText("שגיאה בטעינה: " + e.getMessage()
                + "\nבדקו חיבור לאינטרנט ושחוקי האבטחה ב-Firebase הודבקו");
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
            synchronized (cacheLock) {
                File tmp = new File(getFilesDir(), "perfumes_v5.tmp");
                File target = cacheFile();
                try (ObjectOutputStream out = new ObjectOutputStream(
                        new BufferedOutputStream(new FileOutputStream(tmp)))) {
                    out.writeObject(copy);
                    out.flush();
                } catch (Exception ignored) {
                    tmp.delete();
                    return;
                }
                if (!tmp.renameTo(target)) {
                    target.delete();
                    tmp.renameTo(target);
                }
            }
        }).start();
    }

    // ================= ה-API הנוסף (ScentRev) ושמירה ב-Firebase =================

    /** רושם את כל ה-ID והשמות שכבר טענו כדי למנוע כפילויות */
    private void indexExisting() {
        knownIds.clear();
        knownNames.clear();
        knownNameToId.clear();
        apiIds.clear();
        for (Perfume p : all) {
            if (p.id != null) knownIds.add(p.id);
            String nk = cleanText(p.brand) + "|" + cleanText(p.name);
            knownNames.add(nk);
            if (p.id != null) {
                knownNameToId.put(nk, p.id);
                if (p.id.startsWith("sr_")) apiIds.add(p.id);
            }
        }
    }

    /** מאזין לצומת api_cache ב-Firebase ומוסיף למסך אוטומטית כל בושם חדש שנשמר שם */
    private void listenToApiCache() {
        if (apiCacheListening) return;
        apiCacheListening = true;

        FirebaseDatabase.getInstance().getReference("api_cache")
                .addValueEventListener(new ValueEventListener() {
                    @Override
                    public void onDataChange(@NonNull DataSnapshot snapshot) {
                        if (isFinishing() || isDestroyed()) return;
                        boolean added = false;
                        boolean needsRefresh = false;
                        int nullCount = 0;

                        for (DataSnapshot c : snapshot.getChildren()) {
                            Perfume p = Perfume.from(c);
                            if (p == null) {
                                nullCount++;
                                Log.w("ApiCache", "Perfume.from returned null for key=" + c.getKey() + " val=" + c.getValue());
                                continue;
                            }
                            if (p.id != null) apiIds.add(p.id);
                            String nk = cleanText(p.brand) + "|" + cleanText(p.name);
                            if (knownIds.contains(p.id) || knownNames.contains(nk)) {
                                if (p.id != null && justAddedIds.contains(p.id)) needsRefresh = true;
                                continue;
                            }
                            p.prepareSearch();
                            if (p.id != null) {
                                knownIds.add(p.id);
                                knownNameToId.put(nk, p.id);
                            }
                            knownNames.add(nk);
                            all.add(p);
                            added = true;
                            needsRefresh = true;
                        }

                        if (nullCount > 0) {
                            Log.w("ApiCache", "Skipped " + nullCount + " invalid entries from api_cache");
                            Toast.makeText(MainActivity.this,
                                    "לא הצלחתי לקרוא " + nullCount + " בשמים מ-api_cache (בדוק Logcat: ApiCache)",
                                    Toast.LENGTH_LONG).show();
                        }

                        if (added) {
                            PerfumeApp.all = all;
                            saveCache();
                            buildVocab();
                        }
                        if (needsRefresh) {
                            refresh();
                        }
                    }

                    @Override
                    public void onCancelled(@NonNull DatabaseError error) {
                        Log.e("ApiCache", "Read api_cache failed: " + error.getMessage());
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(MainActivity.this,
                                    "אין הרשאה לקרוא את api_cache ב-Firebase: " + error.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
    }

    /** שואל את ScentRev לפי השם שהוקלד ושומר כל בושם חדש ב-api_cache ב-Firebase */
    private void searchInApi() {
        if (query.isEmpty()) return;
        b.btnSearchApi.setEnabled(false);
        b.btnSearchApi.setText("מחפש ב-ScentRev...");
        String reqQuery = cleanText(query);

        ScentRevApi.search(query, new ScentRevApi.Callback() {
            @Override
            public void onSuccess(List<ScentRevApi.PerfumeItem> results) {
                if (isFinishing() || isDestroyed()) return;
                DatabaseReference cacheRef = FirebaseDatabase.getInstance().getReference("api_cache");
                Set<String> addedNow = new HashSet<>();
                List<String> toWriteIds = new ArrayList<>();
                List<ScentRevApi.PerfumeItem> toWriteItems = new ArrayList<>();

                justAddedIds.clear();
                lastApiQuery = reqQuery;

                for (ScentRevApi.PerfumeItem item : results) {
                    Map<String, Object> map = item.fields;
                    String brand = String.valueOf(map.get("Brand"));
                    String name = String.valueOf(map.get("Perfume"));
                    String nk = cleanText(brand) + "|" + cleanText(name);
                    String id = "sr_" + cleanText(brand + " " + name).replace(' ', '_');
                    if (id.equals("sr_")) continue;

                    // גם אם הבושם כבר במאגר — מציגים אותו מיד בראש התוצאות
                    String existingId = knownNameToId.get(nk);
                    justAddedIds.add(existingId != null ? existingId : id);

                    if (knownNames.contains(nk) || knownIds.contains(id) || !addedNow.add(nk)) {
                        continue;
                    }
                    toWriteIds.add(id);
                    toWriteItems.add(item);
                }

                if (toWriteIds.isEmpty()) {
                    b.btnSearchApi.setEnabled(true);
                    b.btnSearchApi.setText("לא מצאת? חפש ב-ScentRev");
                    refresh();
                    Toast.makeText(MainActivity.this,
                            results.isEmpty() ? "לא נמצאו בשמים ב-ScentRev" : "הבשמים כבר קיימים אצלך",
                            Toast.LENGTH_SHORT).show();
                    return;
                }

                final int totalToSave = toWriteIds.size();
                final int[] savedOk = {0};
                final int[] savedFail = {0};
                final String[] lastError = {""};

                for (int i = 0; i < totalToSave; i++) {
                    final String id = toWriteIds.get(i);
                    Map<String, Object> map = toWriteItems.get(i).fields;

                    cacheRef.child(id).setValue(map)
                            .addOnSuccessListener(unused -> {
                                savedOk[0]++;
                                if (savedOk[0] + savedFail[0] == totalToSave) {
                                    finishApiSave(savedOk[0], savedFail[0], lastError[0]);
                                }
                            })
                            .addOnFailureListener(e -> {
                                savedFail[0]++;
                                justAddedIds.remove(id);
                                lastError[0] = e.getMessage() == null ? "Permission denied" : e.getMessage();
                                Log.e("ApiCache", "Write failed for " + id + ": " + lastError[0]);
                                if (savedOk[0] + savedFail[0] == totalToSave) {
                                    finishApiSave(savedOk[0], savedFail[0], lastError[0]);
                                }
                            });
                }
            }

            @Override
            public void onError(String message) {
                if (isFinishing() || isDestroyed()) return;
                b.btnSearchApi.setEnabled(true);
                b.btnSearchApi.setText("לא מצאת? חפש ב-ScentRev");
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void finishApiSave(int ok, int fail, String err) {
        if (isFinishing() || isDestroyed()) return;
        b.btnSearchApi.setEnabled(true);
        b.btnSearchApi.setText("לא מצאת? חפש ב-ScentRev");
        refresh();
        if (fail > 0) {
            Toast.makeText(MainActivity.this,
                    "שמירה ב-Firebase נכשלה (" + err + ") — בדוק את ה-Rules של api_cache",
                    Toast.LENGTH_LONG).show();
        } else {
            Toast.makeText(MainActivity.this,
                    "נמצאו " + ok + " בשמים חדשים ונשמרו ב-Firebase",
                    Toast.LENGTH_SHORT).show();
        }
    }
}