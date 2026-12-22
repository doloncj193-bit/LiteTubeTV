package com.litetube.tv.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.litetube.tv.R;
import com.litetube.tv.model.CategoryData;
import java.util.List;

/**
 * Sidebar category list supporting both D-pad remote focus and mouse clicks.
 */
public class CategoryAdapter extends RecyclerView.Adapter<CategoryAdapter.VH> {

    public interface OnCategorySelectedListener {
        void onCategorySelected(CategoryData.Category category, int position);
    }

    private final List<CategoryData.Category> categories;
    private final OnCategorySelectedListener listener;
    private int selectedPosition = 0;

    public CategoryAdapter(List<CategoryData.Category> categories, OnCategorySelectedListener listener) {
        this.categories = categories;
        this.listener = listener;
    }

    public void setSelectedPosition(int position) {
        int old = selectedPosition;
        selectedPosition = position;
        notifyItemChanged(old);
        notifyItemChanged(selectedPosition);
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_sidebar_category, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        CategoryData.Category cat = categories.get(position);
        holder.tvName.setText(cat.title);
        holder.tvName.setSelected(position == selectedPosition);
        holder.tvName.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                setSelectedPosition(pos);
                listener.onCategorySelected(categories.get(pos), pos);
            }
        });
    }

    @Override
    public int getItemCount() {
        return categories.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvName;

        VH(@NonNull View itemView) {
            super(itemView);
            tvName = (TextView) itemView;
        }
    }
}
