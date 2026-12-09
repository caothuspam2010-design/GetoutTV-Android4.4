package com.linor.vn.getout.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.linor.vn.getout.R;
import com.linor.vn.getout.model.TabItem;

import java.util.ArrayList;
import java.util.List;

public class TabAdapter extends RecyclerView.Adapter<TabAdapter.TabViewHolder> {

    public interface OnTabClickListener {
        void onTabClick(TabItem tab, int position);
    }

    private List<TabItem> items = new ArrayList<>();
    private int selectedPosition = 0;
    private final OnTabClickListener listener;

    public TabAdapter(List<TabItem> items, OnTabClickListener listener) {
        if (items != null) {
            this.items = items;
        }
        this.listener = listener;
    }

    public void setSelectedPosition(int position) {
        if (position < 0 || position >= items.size() || position == selectedPosition) {
            return;
        }
        int oldPos = selectedPosition;
        selectedPosition = position;
        notifyItemChanged(oldPos);
        notifyItemChanged(selectedPosition);
    }

    public int getSelectedPosition() {
        return selectedPosition;
    }

    public void updateTabTitle(int tabType, String newTitle) {
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).getType() == tabType) {
                items.get(i).setTitle(newTitle);
                notifyItemChanged(i);
                return;
            }
        }
    }

    @NonNull
    @Override
    public TabViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_tab, parent, false);
        return new TabViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull TabViewHolder holder, int position) {
        TabItem item = items.get(position);
        holder.title.setText(item.getTitle());
        holder.icon.setImageResource(item.getIconRes());
        holder.itemView.setSelected(position == selectedPosition);
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    class TabViewHolder extends RecyclerView.ViewHolder {
        ImageView icon;
        TextView title;

        TabViewHolder(@NonNull View itemView) {
            super(itemView);
            icon = (ImageView) itemView.findViewById(R.id.iconTab);
            title = (TextView) itemView.findViewById(R.id.titleTab);

            itemView.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                @Override
                public void onFocusChange(View v, boolean hasFocus) {
                    v.animate().cancel();
                    if (hasFocus) {
                        v.animate().scaleX(1.06f).scaleY(1.06f).setDuration(100).start();
                    } else {
                        v.animate().scaleX(1.0f).scaleY(1.0f).setDuration(100).start();
                    }
                }
            });

            itemView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    int pos = getAdapterPosition();
                    if (pos == RecyclerView.NO_POSITION || pos >= items.size()) {
                        return;
                    }
                    TabItem clicked = items.get(pos);
                    // Only highlight content tabs; modal actions (Search/Update/Settings) keep active content tab selected
                    if (clicked.getType() != TabItem.TYPE_SETTINGS
                            && clicked.getType() != TabItem.TYPE_SEARCH
                            && clicked.getType() != TabItem.TYPE_UPDATE) {
                        setSelectedPosition(pos);
                    }
                    if (listener != null) {
                        listener.onTabClick(clicked, pos);
                    }
                }
            });
        }
    }
}
