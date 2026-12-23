package com.litetube.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

/**
 * Fresh, ultra-lightweight pure-Android TV browser built for Android 4.4.4 (KitKat).
 * Zero AndroidX / zero Glide / zero ExoPlayer / zero MultiDex overhead.
 */
public class MainActivity extends Activity {

    private LinearLayout catContainer;
    private LinearLayout subContainer;
    private HorizontalScrollView subScroll;
    private GridView grid;
    private ProgressBar loading;
    private TextView tvEmpty;
    private EditText etSearch;

    private final List<YouTube.Video> videos = new ArrayList<>();
    private VideoGridAdapter adapter;
    private List<YouTube.Category> categories;
    private YouTube.Category currentCat;
    private YouTube.Sub currentSub;
    private String activeSearch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        categories = YouTube.categories();
        setContentView(buildUi());

        if (!categories.isEmpty()) {
            selectCategory(categories.get(0));
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#111111"));

        // --- Top Bar ---
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Color.parseColor("#1B1B1B"));
        top.setPadding(dp(10), dp(8), dp(10), dp(8));

        TextView brand = new TextView(this);
        brand.setText("LiteTube TV 3.0");
        brand.setTextColor(Color.parseColor("#FF5252"));
        brand.setTextSize(17);
        brand.setPadding(0, 0, dp(10), 0);
        top.addView(brand);

        etSearch = new EditText(this);
        etSearch.setHint("Search YouTube...");
        etSearch.setHintTextColor(Color.parseColor("#999999"));
        etSearch.setTextColor(Color.WHITE);
        etSearch.setSingleLine(true);
        etSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        etSearch.setBackgroundColor(Color.parseColor("#2A2A2A"));
        etSearch.setPadding(dp(8), dp(5), dp(8), dp(5));
        etSearch.setOnEditorActionListener((v, actId, ev) -> {
            if (actId == EditorInfo.IME_ACTION_SEARCH || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                doSearch();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        sp.setMargins(0, 0, dp(6), 0);
        top.addView(etSearch, sp);

        top.addView(topBtn("Go", v -> doSearch()));
        top.addView(topBtn("Update", v -> Updater.check(this)));
        top.addView(topBtn("Settings", v -> showSettings()));
        top.addView(topBtn("Exit", v -> confirmExit()));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // --- Body (Left Categories + Right Content) ---
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.HORIZONTAL);

        ScrollView catScroll = new ScrollView(this);
        catScroll.setBackgroundColor(Color.parseColor("#161616"));
        catContainer = new LinearLayout(this);
        catContainer.setOrientation(LinearLayout.VERTICAL);
        catContainer.setPadding(dp(6), dp(8), dp(6), dp(8));
        for (final YouTube.Category c : categories) {
            Button b = new Button(this);
            b.setText(c.name);
            b.setAllCaps(false);
            b.setTextColor(Color.WHITE);
            b.setTextSize(14);
            b.setBackgroundResource(R.drawable.btn_bg);
            b.setFocusable(true);
            b.setClickable(true);
            b.setOnClickListener(v -> selectCategory(c));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(40));
            lp.setMargins(0, 0, 0, dp(6));
            catContainer.addView(b, lp);
        }
        catScroll.addView(catContainer);
        body.addView(catScroll, new LinearLayout.LayoutParams(
                dp(135), ViewGroup.LayoutParams.MATCH_PARENT));

        // Right column
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(8), dp(6), dp(8), dp(6));

        subScroll = new HorizontalScrollView(this);
        subScroll.setHorizontalScrollBarEnabled(false);
        subContainer = new LinearLayout(this);
        subContainer.setOrientation(LinearLayout.HORIZONTAL);
        subScroll.addView(subContainer);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.setMargins(0, 0, 0, dp(6));
        right.addView(subScroll, subLp);

        FrameLayout gridWrap = new FrameLayout(this);
        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(8));
        grid.setVerticalSpacing(dp(8));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setSelector(R.drawable.card_bg);
        grid.setDrawSelectorOnTop(false);
        adapter = new VideoGridAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> {
            if (pos >= 0 && pos < videos.size()) {
                openVideo(videos.get(pos));
            }
        });
        gridWrap.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        loading = new ProgressBar(this);
        FrameLayout.LayoutParams lpLoad = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        gridWrap.addView(loading, lpLoad);

        tvEmpty = new TextView(this);
        tvEmpty.setTextColor(Color.parseColor("#CCCCCC"));
        tvEmpty.setTextSize(15);
        tvEmpty.setGravity(Gravity.CENTER);
        tvEmpty.setVisibility(View.GONE);
        gridWrap.addView(tvEmpty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        right.addView(gridWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        body.addView(right, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        root.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private Button topBtn(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setBackgroundResource(R.drawable.btn_bg);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setFocusable(true);
        b.setClickable(true);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        lp.setMargins(0, 0, dp(6), 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void selectCategory(YouTube.Category cat) {
        currentCat = cat;
        activeSearch = null;
        subContainer.removeAllViews();
        if (cat.isHome || cat.subs.isEmpty()) {
            subScroll.setVisibility(View.GONE);
            currentSub = null;
            fetchHome();
        } else {
            subScroll.setVisibility(View.VISIBLE);
            for (int i = 0; i < cat.subs.size(); i++) {
                final YouTube.Sub sub = cat.subs.get(i);
                Button chip = new Button(this);
                chip.setText(sub.name);
                chip.setAllCaps(false);
                chip.setTextColor(Color.WHITE);
                chip.setTextSize(13);
                chip.setBackgroundResource(R.drawable.chip_bg);
                chip.setPadding(dp(12), 0, dp(12), 0);
                chip.setFocusable(true);
                chip.setClickable(true);
                chip.setSelected(i == 0);
                chip.setOnClickListener(v -> {
                    for (int j = 0; j < subContainer.getChildCount(); j++) {
                        subContainer.getChildAt(j).setSelected(false);
                    }
                    v.setSelected(true);
                    currentSub = sub;
                    activeSearch = null;
                    fetchQuery(sub.query);
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
                lp.setMargins(0, 0, dp(6), 0);
                subContainer.addView(chip, lp);
            }
            currentSub = cat.subs.get(0);
            fetchQuery(currentSub.query);
        }
    }

    private void doSearch() {
        String q = etSearch.getText().toString().trim();
        if (q.isEmpty()) return;
        activeSearch = q;
        subScroll.setVisibility(View.GONE);
        fetchQuery(q);
    }

    private void fetchHome() {
        showLoading();
        new Thread(() -> {
            try {
                final List<YouTube.Video> res = YouTube.loadHome();
                runOnUiThread(() -> showList(res, null));
            } catch (Exception e) {
                runOnUiThread(() -> showList(null, "Error: " + e.getMessage()));
            }
        }).start();
    }

    private void fetchQuery(final String q) {
        showLoading();
        new Thread(() -> {
            try {
                final List<YouTube.Video> res = YouTube.search(q);
                runOnUiThread(() -> showList(res, null));
            } catch (Exception e) {
                runOnUiThread(() -> showList(null, "Error: " + e.getMessage()));
            }
        }).start();
    }

    private void showLoading() {
        loading.setVisibility(View.VISIBLE);
        tvEmpty.setVisibility(View.GONE);
        grid.setVisibility(View.GONE);
    }

    private void showList(List<YouTube.Video> res, String err) {
        loading.setVisibility(View.GONE);
        videos.clear();
        if (res != null && !res.isEmpty()) {
            videos.addAll(res);
            adapter.notifyDataSetChanged();
            grid.setVisibility(View.VISIBLE);
            tvEmpty.setVisibility(View.GONE);
        } else {
            adapter.notifyDataSetChanged();
            grid.setVisibility(View.GONE);
            tvEmpty.setVisibility(View.VISIBLE);
            tvEmpty.setText(err != null ? err : "No videos found.");
        }
    }

    private void openVideo(final YouTube.Video v) {
        final ProgressDialog pd = ProgressDialog.show(this, null, "Opening video...", true, true);
        new Thread(() -> {
            final YouTube.StreamResult sr = YouTube.resolve(v.id);
            runOnUiThread(() -> {
                if (pd.isShowing()) pd.dismiss();
                if (!TextUtils.isEmpty(sr.mp4Url)) {
                    Intent i = new Intent(MainActivity.this, VideoPlayerActivity.class);
                    i.putExtra("video", v);
                    i.putExtra("url", sr.mp4Url);
                    i.putExtra("ua", sr.mp4Ua);
                    startActivity(i);
                } else {
                    Intent i = new Intent(MainActivity.this, WebPlayerActivity.class);
                    i.putExtra("video", v);
                    i.putExtra("mode", sr.playableInEmbed ? 0 : 1);
                    startActivity(i);
                }
            });
        }).start();
    }

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(12), dp(16), dp(8));

        TextView lbl = new TextView(this);
        lbl.setText("Live Update JSON URL:");
        box.addView(lbl);

        final EditText et = new EditText(this);
        et.setText(Updater.getUrl(this));
        et.setSingleLine(true);
        box.addView(et);

        new AlertDialog.Builder(this)
                .setTitle("Settings (v3.0.0)")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Updater.setUrl(this, et.getText().toString());
                    Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmExit() {
        new AlertDialog.Builder(this)
                .setTitle("Exit LiteTube TV")
                .setMessage("Exit app?")
                .setPositiveButton("Exit", (d, w) -> finish())
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        confirmExit();
    }

    // --- Pure 16:9 thumbnail ImageView ---
    private static final class Thumb169 extends ImageView {
        Thumb169(Activity a) {
            super(a);
            setScaleType(ScaleType.CENTER_CROP);
            setBackgroundColor(Color.parseColor("#222222"));
        }

        @Override
        protected void onMeasure(int wSpec, int hSpec) {
            int w = MeasureSpec.getSize(wSpec);
            int h = Math.round(w * 9f / 16f);
            setMeasuredDimension(w, h);
        }
    }

    private final class VideoGridAdapter extends BaseAdapter {
        @Override public int getCount() { return videos.size(); }
        @Override public Object getItem(int pos) { return videos.get(pos); }
        @Override public long getItemId(int pos) { return pos; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            Holder h;
            if (convertView == null) {
                LinearLayout card = new LinearLayout(MainActivity.this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackgroundResource(R.drawable.card_bg);
                card.setPadding(dp(4), dp(4), dp(4), dp(6));

                FrameLayout tf = new FrameLayout(MainActivity.this);
                Thumb169 img = new Thumb169(MainActivity.this);
                tf.addView(img, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView dur = new TextView(MainActivity.this);
                dur.setBackgroundColor(Color.parseColor("#CC000000"));
                dur.setTextColor(Color.WHITE);
                dur.setTextSize(10);
                dur.setPadding(dp(4), dp(1), dp(4), dp(1));
                FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM | Gravity.RIGHT);
                dlp.setMargins(0, 0, dp(4), dp(4));
                tf.addView(dur, dlp);
                card.addView(tf, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

                TextView title = new TextView(MainActivity.this);
                title.setTextColor(Color.WHITE);
                title.setTextSize(12);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                title.setPadding(dp(2), dp(4), dp(2), 0);
                card.addView(title);

                TextView ch = new TextView(MainActivity.this);
                ch.setTextColor(Color.parseColor("#AAAAAA"));
                ch.setTextSize(10);
                ch.setSingleLine(true);
                ch.setEllipsize(TextUtils.TruncateAt.END);
                ch.setPadding(dp(2), dp(1), dp(2), 0);
                card.addView(ch);

                h = new Holder(img, dur, title, ch);
                card.setTag(h);
                convertView = card;
            } else {
                h = (Holder) convertView.getTag();
            }

            YouTube.Video v = videos.get(pos);
            Net.bindThumb(h.img, v.thumb);
            h.dur.setText(v.duration);
            h.dur.setVisibility(TextUtils.isEmpty(v.duration) ? View.GONE : View.VISIBLE);
            h.title.setText(v.title);
            h.ch.setText(v.channel);
            return convertView;
        }
    }

    private static final class Holder {
        final ImageView img;
        final TextView dur, title, ch;
        Holder(ImageView img, TextView dur, TextView title, TextView ch) {
            this.img = img; this.dur = dur; this.title = title; this.ch = ch;
        }
    }
}
