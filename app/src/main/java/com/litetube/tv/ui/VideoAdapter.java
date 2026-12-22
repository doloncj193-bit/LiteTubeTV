package com.litetube.tv.ui;

import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.litetube.tv.R;
import com.litetube.tv.model.VideoItem;
import java.util.ArrayList;
import java.util.List;

/**
 * Grid adapter for video cards with lightweight Glide thumbnail loading.
 */
public class VideoAdapter extends RecyclerView.Adapter<VideoAdapter.VH> {

    public interface OnVideoClickListener {
        void onVideoClick(VideoItem video);
    }

    private final List<VideoItem> videos = new ArrayList<>();
    private final OnVideoClickListener listener;

    public VideoAdapter(OnVideoClickListener listener) {
        this.listener = listener;
    }

    public void setVideos(List<VideoItem> list) {
        videos.clear();
        if (list != null) {
            videos.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_video_card, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        VideoItem item = videos.get(position);
        holder.tvTitle.setText(item.title);
        holder.tvDuration.setText(item.getFormattedDuration());

        StringBuilder meta = new StringBuilder();
        if (!TextUtils.isEmpty(item.author)) {
            meta.append(item.author);
        }
        if (!TextUtils.isEmpty(item.viewsText)) {
            if (meta.length() > 0) meta.append(" • ");
            meta.append(item.viewsText);
        }
        holder.tvMeta.setText(meta.toString());

        Glide.with(holder.ivThumbnail.getContext())
                .load(item.thumbnailUrl)
                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                .centerCrop()
                .into(holder.ivThumbnail);

        holder.itemView.setOnClickListener(v -> {
            int pos = holder.getAdapterPosition();
            if (pos != RecyclerView.NO_POSITION) {
                listener.onVideoClick(videos.get(pos));
            }
        });
    }

    @Override
    public int getItemCount() {
        return videos.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final ImageView ivThumbnail;
        final TextView tvDuration;
        final TextView tvTitle;
        final TextView tvMeta;

        VH(@NonNull View itemView) {
            super(itemView);
            ivThumbnail = itemView.findViewById(R.id.ivThumbnail);
            tvDuration = itemView.findViewById(R.id.tvDuration);
            tvTitle = itemView.findViewById(R.id.tvTitle);
            tvMeta = itemView.findViewById(R.id.tvMeta);
        }
    }
}
