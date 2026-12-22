package com.litetube.tv.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.litetube.tv.R;
import com.litetube.tv.model.CategoryData;
import java.util.ArrayList;
import java.util.List;

/**
 * Horizontal subcategory chip bar (country/series/sport wise).
 */
public class SubCategoryAdapter extends RecyclerView.Adapter<SubCategoryAdapter.VH> {

    public interface OnSubCategorySelectedListener {
        void onSubCategorySelected(CategoryData.SubCategory subCategory);
    }

    private final List<CategoryData.SubCategory> items = new ArrayList<>();
    private final OnSubCategorySelectedListener listener;
    private int selectedPosition = 0;

    public SubCategoryAdapter(OnSubCategorySelectedListener listener) {
        this.listener = listener;
    }

    public void setSubCategories(List<CategoryData.SubCategory> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        selectedPosition = 0;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_subcategory_chip, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        CategoryData.SubCategory sub = items.get(position);
        holder.tvChip.setText(sub.name);
        holder.tvChip.setSelected(position == selectedPosition);
        holder.tvChip.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                int old = selectedPosition;
                selectedPosition = pos;
                notifyItemChanged(old);
                notifyItemChanged(selectedPosition);
                listener.onSubCategorySelected(items.get(pos));
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView tvChip;

        VH(@NonNull View itemView) {
            super(itemView);
            tvChip = (TextView) itemView;
        }
    }
}
