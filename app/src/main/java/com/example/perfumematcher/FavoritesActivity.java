package com.example.perfumematcher;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.example.perfumematcher.databinding.ActivityFavoritesBinding;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.ValueEventListener;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** מסך המועדפים: מציג את הבשמים שסומנו בלב, באותה רשימה כמו המסך הראשי. */
public class FavoritesActivity extends AppCompatActivity {
    private final Set<String> favs = new HashSet<>();
    private ActivityFavoritesBinding b;
    private PerfumeAdapter adapter;
    private DatabaseReference ref;
    private ValueEventListener listener;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityFavoritesBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        PerfumeApp.fitInsets(b.getRoot());
        b.btnBack.setOnClickListener(v -> finish());

        adapter = new PerfumeAdapter(favs,
                p -> startActivity(new Intent(this, DetailsActivity.class).putExtra("perfume", p)),
                p -> ref.child(p.id).removeValue());   // לחיצה על הלב מסירה מהמועדפים
        b.rvFavs.setLayoutManager(new LinearLayoutManager(this));
        b.rvFavs.setAdapter(adapter);

        // כל שינוי במועדפים ב-Firebase מרענן את הרשימה
        ref = PerfumeApp.favorites(this);
        listener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot s) {
                favs.clear();
                for (DataSnapshot c : s.getChildren()) favs.add(c.getKey());
                List<Perfume> list = new ArrayList<>();
                for (Perfume p : PerfumeApp.all) if (favs.contains(p.id)) list.add(p);
                adapter.setItems(list);
                b.tvEmpty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
            }

            @Override
            public void onCancelled(@NonNull DatabaseError e) { }
        };
        ref.addValueEventListener(listener);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ref.removeEventListener(listener);
    }
}
