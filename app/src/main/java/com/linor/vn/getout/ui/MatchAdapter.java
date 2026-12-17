package com.linor.vn.getout.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.DecodeFormat;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.request.RequestOptions;
import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;

import java.util.ArrayList;
import java.util.List;

public class MatchAdapter extends RecyclerView.Adapter<MatchAdapter.MatchViewHolder> {

    public interface OnItemClickListener {
        void onItemClick(MatchItem item);
    }

    public interface OnItemLongClickListener {
        void onItemLongClick(MatchItem item);
    }

    public interface OnItemFocusListener {
        void onItemFocused(MatchItem item, View cardView);
    }

    private List<MatchItem> items = new ArrayList<>();
    private final OnItemClickListener listener;
    private final OnItemLongClickListener longClickListener;
    private final OnItemFocusListener focusListener;
    private final RequestOptions glideOptions = new RequestOptions()
            .format(DecodeFormat.PREFER_RGB_565)
            .diskCacheStrategy(DiskCacheStrategy.ALL)
            .override(128, 128);

    public MatchAdapter(List<MatchItem> items, OnItemClickListener listener) {
        this(items, listener, null, null);
    }

    public MatchAdapter(List<MatchItem> items,
                        OnItemClickListener listener,
                        OnItemLongClickListener longClickListener) {
        this(items, listener, longClickListener, null);
    }

    public MatchAdapter(List<MatchItem> items,
                        OnItemClickListener listener,
                        OnItemLongClickListener longClickListener,
                        OnItemFocusListener focusListener) {
        if (items != null) {
            this.items = items;
        }
        this.listener = listener;
        this.longClickListener = longClickListener;
        this.focusListener = focusListener;
    }

    public void setItems(List<MatchItem> newItems) {
        this.items = (newItems != null) ? newItems : new ArrayList<MatchItem>();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public MatchViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_match, parent, false);
        return new MatchViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull MatchViewHolder holder, int position) {
        MatchItem item = items.get(position);

        holder.tvTitle.setText(item.getTitle());
        holder.tvSubtitle.setText(item.getSubtitle());

        String timeText = item.getTime();
        if (timeText == null || timeText.isEmpty()) {
            timeText = item.isLive() ? "LIVE" : "LỊCH";
        }
        holder.tvTime.setText(timeText);

        if (item.isLive()) {
            holder.tvLiveBadge.setVisibility(View.VISIBLE);
            holder.tvSoonBadge.setVisibility(View.GONE);
        } else if (item.isUpcomingSoon()) {
            holder.tvLiveBadge.setVisibility(View.GONE);
            holder.tvSoonBadge.setVisibility(View.VISIBLE);
        } else {
            holder.tvLiveBadge.setVisibility(View.GONE);
            holder.tvSoonBadge.setVisibility(View.GONE);
        }

        int svCount = Math.max(1, item.getStreamSources().size());
        holder.tvServerBadge.setText(svCount + " SV");

        int fallbackRes = getSportFallbackIcon(item);
        String logoUrl = pickLogoUrl(item);
        if (isHttpUrl(logoUrl)) {
            Glide.with(holder.itemView.getContext())
                    .load(logoUrl)
                    .placeholder(fallbackRes)
                    .error(fallbackRes)
                    .apply(glideOptions)
                    .into(holder.imgMatchLogo);
        } else {
            try {
                Glide.with(holder.itemView.getContext()).clear(holder.imgMatchLogo);
            } catch (IllegalArgumentException ignored) {
            }
            holder.imgMatchLogo.setImageResource(fallbackRes);
        }

        // Reset transform cleanly in case recycled while scaled
        holder.itemView.animate().cancel();
        float scale = holder.itemView.hasFocus() ? 1.05f : 1.0f;
        holder.itemView.setScaleX(scale);
        holder.itemView.setScaleY(scale);
    }

    private static int getSportFallbackIcon(MatchItem item) {
        if (!item.isFootball()) return R.drawable.television;
        String sport = item.getSportType();
        if (MatchItem.SPORT_BASKETBALL.equals(sport)) return R.drawable.basketball;
        if (MatchItem.SPORT_VOLLEYBALL.equals(sport)) return R.drawable.volleyball;
        if (MatchItem.SPORT_ESPORTS.equals(sport)) return R.drawable.game;
        if (MatchItem.SPORT_OTHER.equals(sport)) return R.drawable.tennis;
        return R.drawable.soccerball;
    }

    private static String pickLogoUrl(MatchItem item) {
        if (isHttpUrl(item.getTeam1Logo())) return item.getTeam1Logo();
        if (isHttpUrl(item.getPosterUrl())) return item.getPosterUrl();
        if (isHttpUrl(item.getTeam2Logo())) return item.getTeam2Logo();
        return null;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    private static boolean isHttpUrl(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    @Override
    public void onViewRecycled(@NonNull MatchViewHolder holder) {
        super.onViewRecycled(holder);
        holder.itemView.animate().cancel();
        holder.itemView.setScaleX(1.0f);
        holder.itemView.setScaleY(1.0f);
        try {
            Glide.with(holder.itemView.getContext()).clear(holder.imgMatchLogo);
        } catch (IllegalArgumentException ignored) {
        }
    }

    class MatchViewHolder extends RecyclerView.ViewHolder {
        TextView tvTime;
        TextView tvLiveBadge;
        TextView tvSoonBadge;
        TextView tvServerBadge;
        ImageView imgMatchLogo;
        TextView tvTitle;
        TextView tvSubtitle;

        MatchViewHolder(@NonNull View itemView) {
            super(itemView);
            tvTime = (TextView) itemView.findViewById(R.id.tvTime);
            tvLiveBadge = (TextView) itemView.findViewById(R.id.tvLiveBadge);
            tvSoonBadge = (TextView) itemView.findViewById(R.id.tvSoonBadge);
            tvServerBadge = (TextView) itemView.findViewById(R.id.tvServerBadge);
            imgMatchLogo = (ImageView) itemView.findViewById(R.id.imgMatchLogo);
            tvTitle = (TextView) itemView.findViewById(R.id.tvTitle);
            tvSubtitle = (TextView) itemView.findViewById(R.id.tvSubtitle);

            itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    v.animate().cancel();
                    if (hasFocus) {
                        v.animate().scaleX(1.05f).scaleY(1.05f).setDuration(100).start();
                        int pos = getAdapterPosition();
                        if (focusListener != null && pos != RecyclerView.NO_POSITION && pos < items.size()) {
                            focusListener.onItemFocused(items.get(pos), v);
                        }
                    } else {
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start();
                    }
                }
            });

            itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int pos = getAdapterPosition();
                    if (listener != null && pos != RecyclerView.NO_POSITION && pos < items.size()) {
                        listener.onItemClick(items.get(pos));
                    }
                }
            });

            itemView.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    int pos = getAdapterPosition();
                    if (longClickListener != null && pos != RecyclerView.NO_POSITION && pos < items.size()) {
                        longClickListener.onItemLongClick(items.get(pos));
                        return true;
                    }
                    return false;
                }
            });
        }
    }
}
