package com.linor.vn.getout.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Adapter for the Player Pro right-side Quick Match Drawer.
 */
public class QuickMatchAdapter extends RecyclerView.Adapter<QuickMatchAdapter.QuickViewHolder> {

    public interface OnQuickMatchSelectedListener {
        void onQuickMatchSelected(MatchItem item);
    }

    private final List<MatchItem> items = new ArrayList<>();
    private final OnQuickMatchSelectedListener listener;
    private String currentPlayingKey = "";

    public QuickMatchAdapter(OnQuickMatchSelectedListener listener) {
        this.listener = listener;
    }

    public void setMatches(List<MatchItem> matches, String playingKey) {
        items.clear();
        if (matches != null) {
            items.addAll(matches);
        }
        this.currentPlayingKey = playingKey != null ? playingKey : "";
        notifyDataSetChanged();
    }

    public int findIndexByKey(String key) {
        if (key == null || key.isEmpty()) return 0;
        for (int i = 0; i < items.size(); i++) {
            if (key.equals(items.get(i).getUniqueKey())) {
                return i;
            }
        }
        return 0;
    }

    @NonNull
    @Override
    public QuickViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_quick_match, parent, false);
        return new QuickViewHolder(v);
    }

    @Override
    public void onBindViewHolder(@NonNull QuickViewHolder holder, int position) {
        MatchItem item = items.get(position);
        boolean isPlaying = currentPlayingKey.equals(item.getUniqueKey());
        holder.tvIndex.setText(String.format(Locale.ROOT, "%02d", position + 1));
        holder.tvTitle.setText(item.getTitle());
        holder.tvTitle.setTextColor(isPlaying ? 0xFF00E5FF : 0xFFFFFFFF);
        holder.tvSubtitle.setText(item.getSubtitle());
        holder.tvLive.setVisibility(item.isLive() ? View.VISIBLE : View.GONE);
        holder.tvPlaying.setVisibility(isPlaying ? View.VISIBLE : View.GONE);
        holder.itemView.setSelected(isPlaying);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    class QuickViewHolder extends RecyclerView.ViewHolder {
        TextView tvIndex;
        TextView tvTitle;
        TextView tvSubtitle;
        TextView tvLive;
        TextView tvPlaying;

        QuickViewHolder(@NonNull View itemView) {
            super(itemView);
            tvIndex = (TextView) itemView.findViewById(R.id.tvQuickIndex);
            tvTitle = (TextView) itemView.findViewById(R.id.tvQuickTitle);
            tvSubtitle = (TextView) itemView.findViewById(R.id.tvQuickSubtitle);
            tvLive = (TextView) itemView.findViewById(R.id.tvQuickLive);
            tvPlaying = (TextView) itemView.findViewById(R.id.tvQuickPlaying);

            itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int pos = getAdapterPosition();
                    if (listener != null && pos != RecyclerView.NO_POSITION && pos < items.size()) {
                        listener.onQuickMatchSelected(items.get(pos));
                    }
                }
            });
        }
    }
}
