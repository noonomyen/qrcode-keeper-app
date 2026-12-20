package com.noonomyen.qrcodekeeper.ui;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;

import com.noonomyen.qrcodekeeper.R;
import com.noonomyen.qrcodekeeper.data.QrEntry;
import com.noonomyen.qrcodekeeper.qr.QrCodec;
import com.noonomyen.qrcodekeeper.qr.QrMatrix;
import com.noonomyen.qrcodekeeper.qr.QrRenderer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

public final class QrAdapter extends BaseAdapter {

    public interface Listener {
        void onOpen(QrEntry entry);

        void onRename(QrEntry entry);

        void onDelete(QrEntry entry);

        void onInspect(QrEntry entry);
    }

    private final Context context;
    private final LayoutInflater inflater;
    private final Listener listener;
    private final int thumbSizePx;
    private final List<QrEntry> items = new ArrayList<>();
    private final Map<Long, Bitmap> thumbnails = new HashMap<>();
    private final List<Bitmap> pendingRecycle = new ArrayList<>();
    private final Set<Long> pendingThumbnails = new HashSet<>();
    private final Set<Long> failedThumbnails = new HashSet<>();
    private final ExecutorService thumbnailExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile boolean released;

    public QrAdapter(Context context, Listener listener) {
        this.context = context;
        this.inflater = LayoutInflater.from(context);
        this.listener = listener;
        this.thumbSizePx = Math.round(50 * context.getResources().getDisplayMetrics().density);
    }

    public void setItems(List<QrEntry> entries) {
        recyclePending();
        items.clear();
        items.addAll(entries);

        Set<Long> liveIds = new HashSet<>();
        for (QrEntry entry : entries) {
            liveIds.add(entry.id);
        }
        failedThumbnails.retainAll(liveIds);
        java.util.Iterator<Map.Entry<Long, Bitmap>> iterator = thumbnails.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Long, Bitmap> entry = iterator.next();
            if (!liveIds.contains(entry.getKey())) {
                Bitmap stale = entry.getValue();
                iterator.remove();
                if (stale != null && !stale.isRecycled()) {
                    pendingRecycle.add(stale);
                }
            }
        }
        notifyDataSetChanged();
    }

    private void recyclePending() {
        for (Bitmap bitmap : pendingRecycle) {
            if (!bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
        pendingRecycle.clear();
    }

    public void release() {
        released = true;
        thumbnailExecutor.shutdownNow();
        pendingThumbnails.clear();
        failedThumbnails.clear();
        recyclePending();
        for (Bitmap bitmap : thumbnails.values()) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
        }
        thumbnails.clear();
        items.clear();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public QrEntry getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @Override
    public boolean hasStableIds() {
        return true;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        Holder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_qr, parent, false);
            holder = new Holder(convertView);
            convertView.setTag(holder);
        } else {
            holder = (Holder) convertView.getTag();
        }

        QrEntry entry = items.get(position);
        holder.name.setText(entry.name);
        holder.date.setText(Dates.format(entry.createdAt));

        Bitmap thumbnail = thumbnails.get(entry.id);
        if (thumbnail == null && !released && !failedThumbnails.contains(entry.id)
                && pendingThumbnails.add(entry.id)) {
            final QrEntry target = entry;
            try {
                thumbnailExecutor.execute(() -> {
                    Bitmap created = createThumbnail(target);
                    mainHandler.post(() -> onThumbnailReady(target.id, created));
                });
            } catch (RejectedExecutionException e) {
                pendingThumbnails.remove(entry.id);
            }
        }
        if (thumbnail != null) {
            holder.thumb.setImageTintList(null);
            holder.thumb.setImageBitmap(thumbnail);
        } else {
            holder.thumb.setImageResource(R.drawable.ic_qr);
            holder.thumb.setImageTintList(android.content.res.ColorStateList.valueOf(context.getColor(R.color.show_ink)));
        }

        holder.card.setOnClickListener(view -> listener.onOpen(entry));
        holder.card.setOnLongClickListener(view -> {
            listener.onInspect(entry);
            return true;
        });
        holder.rename.setOnClickListener(view -> listener.onRename(entry));
        holder.delete.setOnClickListener(view -> listener.onDelete(entry));
        return convertView;
    }

    private void onThumbnailReady(long id, Bitmap bitmap) {
        pendingThumbnails.remove(id);
        if (released) {
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
            return;
        }
        boolean live = false;
        for (QrEntry entry : items) {
            if (entry.id == id) {
                live = true;
                break;
            }
        }
        if (!live || bitmap == null) {
            if (live && bitmap == null) {
                failedThumbnails.add(id);
            }
            if (bitmap != null && !bitmap.isRecycled()) {
                bitmap.recycle();
            }
            return;
        }
        Bitmap old = thumbnails.put(id, bitmap);
        if (old != null && !old.isRecycled()) {
            pendingRecycle.add(old);
        }
        notifyDataSetChanged();
    }

    private Bitmap createThumbnail(QrEntry entry) {
        try {
            QrMatrix matrix = QrCodec.buildMatrix(entry.qr);
            return QrRenderer.toBitmap(matrix, thumbSizePx);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class Holder {
        final View card;
        final ImageView thumb;
        final TextView name;
        final TextView date;
        final ImageButton rename;
        final ImageButton delete;

        Holder(View root) {
            card = root.findViewById(R.id.card);
            thumb = root.findViewById(R.id.thumb);
            thumb.setClipToOutline(true);
            name = root.findViewById(R.id.name);
            date = root.findViewById(R.id.date);
            rename = root.findViewById(R.id.rename);
            delete = root.findViewById(R.id.delete);
        }
    }
}
