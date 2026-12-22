package com.litetube.tv.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.litetube.tv.R;
import com.litetube.tv.model.VideoItem;
import java.util.ArrayList;
import java.util.List;

/**
 * Horizontal suggested videos adapter for the "More Videos" drawer inside PlayerActivity.
 */
public class MoreVideosAdapter extends RecyclerView.Adapter<MoreVideosAdapter.VH> {

    public interface OnMoreVideoClickListener {
        void onMoreVideoClick(VideoItem video);
    }

    private final List<VideoItem> items = new ArrayList<>();
    private final OnMoreVideoClickListener listener;

    public MoreVideosAdapter(OnMoreVideoClickListener listener) {
        this.listener = listener;
    }

    public void setVideos(List<VideoItem> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_more_video, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        VideoItem item = items.get(position);
        holder.tvTitle.setText(item.title);
        Glide.with(holder.ivThumb.getContext())
                .load(item.thumbnailUrl)
                .centerCrop()
                .into(holder.ivThumb);

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onMoreVideoClick(items.get(pos));
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ImageView ivThumb;
        final TextView tvTitle;

        VH(@NonNull View itemView) {
            super(itemView);
            ivThumb = itemView.findViewById(R.id.ivMoreThumb);
            tvTitle = itemView.findViewById(R.id.tvMoreTitle);
        }
    }
}
