package com.example.perfumematcher;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.perfumematcher.databinding.ItemPerfumeBinding;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/** רשימת הבשמים (RecyclerView). לחיצה על כרטיס פותחת פרטים, לחיצה על הלב מוסיפה למועדפים. */
public class PerfumeAdapter extends RecyclerView.Adapter<PerfumeAdapter.VH> {
    private List<Perfume> items = new ArrayList<>();
    private final Set<String> favs;
    private final Consumer<Perfume> onClick, onHeart;

    public PerfumeAdapter(Set<String> favs, Consumer<Perfume> onClick, Consumer<Perfume> onHeart) {
        this.favs = favs;
        this.onClick = onClick;
        this.onHeart = onHeart;
    }

    public void setItems(List<Perfume> list) {
        items = list;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(ItemPerfumeBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Perfume p = items.get(position);
        ItemPerfumeBinding b = h.b;
        b.tvLetter.setText(p.name.substring(0, 1).toUpperCase());
        b.tvName.setText(p.name);
        b.tvBrand.setText(p.brand + " · " + p.genderHe());
        if (p.ratingCount > 0) {
            b.tvRating.setVisibility(android.view.View.VISIBLE);
            b.tvRating.setText(String.format(java.util.Locale.US, "★ %.2f · %,d דירוגים", p.rating, p.ratingCount));
        } else {
            b.tvRating.setVisibility(android.view.View.GONE);
        }
        b.tvAccords.setText(p.accordsText(3));
        b.tvSummary.setText(p.summary());
        b.btnHeart.setImageResource(favs.contains(p.id) ? R.drawable.ic_favorite : R.drawable.ic_favorite_border);
        b.btnHeart.setOnClickListener(v -> onHeart.accept(p));
        b.getRoot().setOnClickListener(v -> onClick.accept(p));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ItemPerfumeBinding b;

        VH(ItemPerfumeBinding b) {
            super(b.getRoot());
            this.b = b;
        }
    }
}
