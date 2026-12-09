package com.linor.vn.getout.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.linor.vn.getout.R;
import com.linor.vn.getout.model.MatchItem;
import com.linor.vn.getout.model.SectionItem;

import java.util.ArrayList;
import java.util.List;

public class SectionAdapter extends RecyclerView.Adapter<SectionAdapter.SectionViewHolder> {

    public interface OnMatchItemClickListener {
        void onMatchClick(MatchItem item);
    }

    public interface OnMatchItemLongClickListener {
        void onMatchLongClick(MatchItem item);
    }

    public interface OnMatchFocusListener {
        void onMatchFocused(MatchItem item, View cardView);
    }

    private static final int ACCENT_LIVE = 0xFFEF4444;
    private static final int ACCENT_FAV = 0xFFF59E0B;
    private static final int ACCENT_DEFAULT = 0xFF00E5FF;

    private List<SectionItem> sections = new ArrayList<>();
    private final OnMatchItemClickListener listener;
    private final OnMatchItemLongClickListener longClickListener;
    private final OnMatchFocusListener focusListener;
    private final RecyclerView.RecycledViewPool viewPool = new RecyclerView.RecycledViewPool();

    public SectionAdapter(List<SectionItem> sections, OnMatchItemClickListener listener) {
        this(sections, listener, null, null);
    }

    public SectionAdapter(List<SectionItem> sections,
                          OnMatchItemClickListener listener,
                          OnMatchItemLongClickListener longClickListener) {
        this(sections, listener, longClickListener, null);
    }

    public SectionAdapter(List<SectionItem> sections,
                          OnMatchItemClickListener listener,
                          OnMatchItemLongClickListener longClickListener,
                          OnMatchFocusListener focusListener) {
        if (sections != null) {
            this.sections = sections;
        }
        this.listener = listener;
        this.longClickListener = longClickListener;
        this.focusListener = focusListener;
        viewPool.setMaxRecycledViews(0, 12);
    }

    public void setSections(List<SectionItem> newSections) {
        this.sections = (newSections != null) ? newSections : new ArrayList<SectionItem>();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public SectionViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_section, parent, false);
        return new SectionViewHolder(view, viewPool, listener, longClickListener, focusListener);
    }

    @Override
    public void onBindViewHolder(@NonNull SectionViewHolder holder, int position) {
        SectionItem section = sections.get(position);
        String title = section.getTitle() != null ? section.getTitle() : "";
        holder.tvTitle.setText(title);

        if (title.contains("TRỰC TIẾP") || title.contains("Trực tiếp") || title.contains("🔴")) {
            holder.viewAccent.setBackgroundColor(ACCENT_LIVE);
        } else if (title.contains("YÊU THÍCH") || title.contains("⭐")) {
            holder.viewAccent.setBackgroundColor(ACCENT_FAV);
        } else {
            holder.viewAccent.setBackgroundColor(ACCENT_DEFAULT);
        }

        List<MatchItem> sectionItems = section.getItems();
        int count = (sectionItems != null) ? sectionItems.size() : 0;
        holder.tvCount.setText(count + " trận");

        holder.matchAdapter.setItems(sectionItems);
        holder.layoutManager.scrollToPositionWithOffset(0, 0);
    }

    @Override
    public int getItemCount() {
        return sections.size();
    }

    static class SectionViewHolder extends RecyclerView.ViewHolder {
        View viewAccent;
        TextView tvTitle;
        TextView tvCount;
        RecyclerView rvItems;
        LinearLayoutManager layoutManager;
        MatchAdapter matchAdapter;

        SectionViewHolder(@NonNull View itemView,
                          RecyclerView.RecycledViewPool viewPool,
                          final OnMatchItemClickListener clickListener,
                          final OnMatchItemLongClickListener longClickListener,
                          final OnMatchFocusListener focusListener) {
            super(itemView);
            viewAccent = itemView.findViewById(R.id.viewSectionAccent);
            tvTitle = (TextView) itemView.findViewById(R.id.tvSectionTitle);
            tvCount = (TextView) itemView.findViewById(R.id.tvSectionCount);
            rvItems = (RecyclerView) itemView.findViewById(R.id.rvItems);

            Context context = itemView.getContext();
            layoutManager = new LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false);
            layoutManager.setInitialPrefetchItemCount(3);
            rvItems.setLayoutManager(layoutManager);
            rvItems.setRecycledViewPool(viewPool);
            rvItems.setItemViewCacheSize(3);
            rvItems.setHasFixedSize(true);

            matchAdapter = new MatchAdapter(
                    new ArrayList<MatchItem>(),
                    new MatchAdapter.OnItemClickListener() {
                        @Override
                        public void onItemClick(MatchItem item) {
                            if (clickListener != null) {
                                clickListener.onMatchClick(item);
                            }
                        }
                    },
                    new MatchAdapter.OnItemLongClickListener() {
                        @Override
                        public void onItemLongClick(MatchItem item) {
                            if (longClickListener != null) {
                                longClickListener.onMatchLongClick(item);
                            }
                        }
                    },
                    new MatchAdapter.OnItemFocusListener() {
                        @Override
                        public void onItemFocused(MatchItem item, View cardView) {
                            if (focusListener != null) {
                                focusListener.onMatchFocused(item, cardView);
                            }
                        }
                    });
            rvItems.setAdapter(matchAdapter);
        }
    }
}
