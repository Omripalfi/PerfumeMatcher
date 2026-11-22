package com.example.perfumematcher;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.example.perfumematcher.databinding.ActivityDetailsBinding;
import com.example.perfumematcher.databinding.RowBarBinding;
import com.google.android.material.chip.Chip;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** מסך פרטי בושם: פירמידת ריח, אקורדים, עונות והוספה למועדפים. */
public class DetailsActivity extends AppCompatActivity {
    private ValueEventListener favListener;
    private DatabaseReference favRef;
    private boolean isFav = false;

    @SuppressWarnings("deprecation")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Perfume p = (Perfume) getIntent().getSerializableExtra("perfume");
        if (p == null) {
            finish();
            return;
        }
        ActivityDetailsBinding b = ActivityDetailsBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        PerfumeApp.fitInsets(b.getRoot());

        b.btnBack.setOnClickListener(v -> finish());
        b.tvName.setText(p.name);
        b.tvBrand.setText(p.brand);

        List<String> meta = new ArrayList<>();
        meta.add(p.genderHe());
        if (p.year > 0) meta.add(String.valueOf(p.year));
        if (!p.country.isEmpty()) meta.add(p.country);
        b.tvMeta.setText(String.join(" · ", meta));
        if (p.ratingCount > 0) {
            b.tvRating.setText(String.format(Locale.US, "★ %.2f  ·  %,d דירוגים", p.rating, p.ratingCount));
        } else {
            b.tvRating.setVisibility(android.view.View.GONE);
        }

        // "מידע נוסף": לחיצה חושפת את הקישור, ולחיצה על הקישור פותחת את העמוד ב-Fragrantica
        String link = p.fragranticaUrl();
        android.text.SpannableString underlined = new android.text.SpannableString(
                p.url.startsWith("http") ? p.url : "חיפוש " + p.brand + " " + p.name + " ב-Fragrantica");
        underlined.setSpan(new android.text.style.UnderlineSpan(), 0, underlined.length(), 0);
        b.tvLink.setText(underlined);
        b.btnMoreInfo.setOnClickListener(v -> {
            boolean show = b.boxLink.getVisibility() != android.view.View.VISIBLE;
            b.boxLink.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
            b.btnMoreInfo.setText(show ? "מידע נוסף ▴" : "מידע נוסף ▾");
        });
        b.tvLink.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link))));

        b.tvTop.setText(p.top);
        b.tvMiddle.setText(p.middle);
        b.tvBase.setText(p.base);

        for (String a : p.accords) {
            Chip c = (Chip) getLayoutInflater().inflate(R.layout.chip_filter, b.chipGroupAccords, false);
            c.setText(Perfume.cap(a));
            c.setCheckable(false);
            b.chipGroupAccords.addView(c);
        }
        // עונות וזמן ביום: פס לכל אחד (0-100)
        for (int i = 0; i < 4; i++) addBar(b, Perfume.SEASONS[i], Math.round(p.season[i] * 10));
        addBar(b, "בוקר", Math.max(0, Math.min(100, Math.round(50 - p.night * 10))));
        addBar(b, "ערב", Math.max(0, Math.min(100, Math.round(50 + p.night * 10))));

        // בשמים דומים: 5 הבשמים עם הכי הרבה אקורדים ותווים משותפים
        List<Perfume> others = new ArrayList<>();
        for (Perfume o : PerfumeApp.all) {
            if (o.id.equals(p.id)) continue;
            o.sim = p.similarity(o);
            others.add(o);
        }
        Collections.sort(others, (x, y) -> y.sim != x.sim ? y.sim - x.sim : y.ratingCount - x.ratingCount);
        for (int i = 0; i < 5 && i < others.size(); i++) {
            Perfume o = others.get(i);
            TextView row = (TextView) getLayoutInflater().inflate(R.layout.row_suggestion, b.llSimilar, false);
            row.setText(o.name + " · " + o.brand);
            row.setOnClickListener(v -> startActivity(new Intent(this, DetailsActivity.class).putExtra("perfume", o)));
            b.llSimilar.addView(row);
        }

        // הלב: קורא את המצב מ-Firebase וכותב אליו בלחיצה
        favRef = PerfumeApp.favorites(this).child(p.id);
        favListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                isFav = s.exists();
                b.btnFav.setImageResource(isFav ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
            }

            @Override
            public void onCancelled(@NonNull DatabaseError e) { }
        };
        favRef.addValueEventListener(favListener);
        b.btnFav.setOnClickListener(v -> {
            if (isFav) favRef.removeValue();
            else favRef.setValue(true);
        });
    }

    private void addBar(ActivityDetailsBinding b, String label, int value) {
        RowBarBinding r = RowBarBinding.inflate(getLayoutInflater(), b.llBars, false);
        r.tvBarLabel.setText(label);
        r.bar.setProgress(value);
        b.llBars.addView(r.getRoot());
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (favRef != null && favListener != null) favRef.removeEventListener(favListener);
    }
}
