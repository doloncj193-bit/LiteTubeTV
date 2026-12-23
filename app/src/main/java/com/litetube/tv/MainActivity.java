package com.litetube.tv;

import android.os.Bundle;
import android.text.TextUtils;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.litetube.tv.api.YouTubeApiService;
import com.litetube.tv.model.CategoryData;
import com.litetube.tv.model.VideoItem;
import com.litetube.tv.ui.CategoryAdapter;
import com.litetube.tv.ui.SubCategoryAdapter;
import com.litetube.tv.ui.VideoAdapter;
import com.litetube.tv.util.PrefsManager;
import com.litetube.tv.util.UpdateManager;
import java.util.List;

/**
 * Main TV browser screen with categories, country/series/sport subcategories,
 * search, live update button, settings, and exit button.
 */
public class MainActivity extends AppCompatActivity {

    private RecyclerView rvCategories;
    private RecyclerView rvSubCategories;
    private RecyclerView rvVideos;
    private EditText etSearch;
    private Button btnSearch;
    private Button btnRefresh;
    private Button btnLiveUpdate;
    private Button btnSettings;
    private Button btnExit;
    private Button btnRetry;
    private LinearLayout layoutLoading;
    private LinearLayout layoutError;
    private TextView tvError;

    private CategoryAdapter categoryAdapter;
    private SubCategoryAdapter subCategoryAdapter;
    private VideoAdapter videoAdapter;

    private YouTubeApiService apiService;
    private PrefsManager prefs;

    private CategoryData.Category currentCategory;
    private CategoryData.SubCategory currentSubCategory;
    private String activeSearchQuery = null;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        apiService = new YouTubeApiService(this);
        prefs = new PrefsManager(this);

        bindViews();
        setupAdapters();
        setupListeners();

        List<CategoryData.Category> categories = CategoryData.getAllCategories();
        if (!categories.isEmpty()) {
            onCategorySelected(categories.get(0));
        }
    }

    private void bindViews() {
        rvCategories = findViewById(R.id.rvCategories);
        rvSubCategories = findViewById(R.id.rvSubCategories);
        rvVideos = findViewById(R.id.rvVideos);
        etSearch = findViewById(R.id.etSearch);
        btnSearch = findViewById(R.id.btnSearch);
        btnRefresh = findViewById(R.id.btnRefresh);
        btnLiveUpdate = findViewById(R.id.btnLiveUpdate);
        btnSettings = findViewById(R.id.btnSettings);
        btnExit = findViewById(R.id.btnExit);
        btnRetry = findViewById(R.id.btnRetry);
        layoutLoading = findViewById(R.id.layoutLoading);
        layoutError = findViewById(R.id.layoutError);
        tvError = findViewById(R.id.tvError);
    }

    private void setupAdapters() {
        List<CategoryData.Category> categories = CategoryData.getAllCategories();
        rvCategories.setLayoutManager(new LinearLayoutManager(this));
        categoryAdapter = new CategoryAdapter(categories, (cat, pos) -> onCategorySelected(cat));
        rvCategories.setAdapter(categoryAdapter);

        rvSubCategories.setLayoutManager(
                new LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false));
        subCategoryAdapter = new SubCategoryAdapter(sub -> {
            activeSearchQuery = null;
            currentSubCategory = sub;
            loadQueryVideos(sub.searchQuery);
        });
        rvSubCategories.setAdapter(subCategoryAdapter);

        rvVideos.setLayoutManager(new GridLayoutManager(this, 3));
        videoAdapter = new VideoAdapter(video -> PlayerActivity.start(MainActivity.this, video));
        rvVideos.setAdapter(videoAdapter);
    }

    private void setupListeners() {
        btnSearch.setOnClickListener(v -> triggerSearch());
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                triggerSearch();
                return true;
            }
            return false;
        });

        btnRefresh.setOnClickListener(v -> reloadCurrent());
        btnRetry.setOnClickListener(v -> reloadCurrent());

        btnLiveUpdate.setOnClickListener(v -> UpdateManager.checkForUpdate(MainActivity.this));
        btnSettings.setOnClickListener(v -> showSettingsDialog());
        btnExit.setOnClickListener(v -> confirmExit());
    }

    private void onCategorySelected(CategoryData.Category cat) {
        currentCategory = cat;
        activeSearchQuery = null;
        if (cat.isHome || cat.subCategories.isEmpty()) {
            rvSubCategories.setVisibility(View.GONE);
            currentSubCategory = null;
            loadHomeFeed();
        } else {
            rvSubCategories.setVisibility(View.VISIBLE);
            subCategoryAdapter.setSubCategories(cat.subCategories);
            currentSubCategory = cat.subCategories.get(0);
            loadQueryVideos(currentSubCategory.searchQuery);
        }
    }

    private void triggerSearch() {
        String q = etSearch.getText().toString().trim();
        if (TextUtils.isEmpty(q)) {
            Toast.makeText(this, "Enter something to search", Toast.LENGTH_SHORT).show();
            return;
        }
        activeSearchQuery = q;
        rvSubCategories.setVisibility(View.GONE);
        loadQueryVideos(q);
    }

    private void reloadCurrent() {
        if (!TextUtils.isEmpty(activeSearchQuery)) {
            loadQueryVideos(activeSearchQuery);
        } else if (currentCategory != null && currentCategory.isHome) {
            loadHomeFeed();
        } else if (currentSubCategory != null) {
            loadQueryVideos(currentSubCategory.searchQuery);
        } else {
            loadHomeFeed();
        }
    }

    private void loadHomeFeed() {
        showLoading();
        new Thread(() -> {
            try {
                List<VideoItem> list = apiService.fetchHomeVideos();
                runOnUiThread(() -> showVideos(list));
            } catch (Exception e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    private void loadQueryVideos(String query) {
        showLoading();
        new Thread(() -> {
            try {
                List<VideoItem> list = apiService.searchVideos(query);
                runOnUiThread(() -> showVideos(list));
            } catch (Exception e) {
                runOnUiThread(() -> showError(e.getMessage()));
            }
        }).start();
    }

    private void showLoading() {
        layoutLoading.setVisibility(View.VISIBLE);
        layoutError.setVisibility(View.GONE);
        rvVideos.setVisibility(View.GONE);
    }

    private void showVideos(List<VideoItem> list) {
        layoutLoading.setVisibility(View.GONE);
        layoutError.setVisibility(View.GONE);
        rvVideos.setVisibility(View.VISIBLE);
        videoAdapter.setVideos(list);
        if (list.isEmpty()) {
            showError("No videos found. Try another category or search.");
        }
    }

    private void showError(String msg) {
        layoutLoading.setVisibility(View.GONE);
        rvVideos.setVisibility(View.GONE);
        layoutError.setVisibility(View.VISIBLE);
        tvError.setText(TextUtils.isEmpty(msg) ? "Failed to load videos." : msg);
        btnRetry.requestFocus();
    }

    private void showSettingsDialog() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        container.setPadding(pad, pad, pad, pad);

        TextView lbl1 = new TextView(this);
        lbl1.setText("Custom Invidious/Piped Server URL (optional):");
        container.addView(lbl1);

        EditText etCustomServer = new EditText(this);
        etCustomServer.setHint("https://your-server-url");
        etCustomServer.setText(prefs.getCustomInstanceUrl());
        container.addView(etCustomServer);

        TextView lbl2 = new TextView(this);
        lbl2.setText("Live Update Manifest JSON URL:");
        lbl2.setPadding(0, pad / 2, 0, 0);
        container.addView(lbl2);

        EditText etUpdateUrl = new EditText(this);
        etUpdateUrl.setText(prefs.getUpdateManifestUrl());
        container.addView(etUpdateUrl);

        new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setView(container)
                .setPositiveButton("Save", (d, w) -> {
                    prefs.setCustomInstanceUrl(etCustomServer.getText().toString());
                    prefs.setUpdateManifestUrl(etUpdateUrl.getText().toString());
                    Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmExit() {
        new AlertDialog.Builder(this)
                .setTitle("Exit LiteTube TV")
                .setMessage("Are you sure you want to exit?")
                .setPositiveButton("Exit", (d, w) -> {
                    finishAffinity();
                    System.exit(0);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkLastCrash();
    }

    private void checkLastCrash() {
        android.content.SharedPreferences sp = getSharedPreferences(LiteTubeApp.PREFS_CRASH, MODE_PRIVATE);
        String crash = sp.getString(LiteTubeApp.KEY_LAST_CRASH, null);
        if (!TextUtils.isEmpty(crash)) {
            sp.edit().remove(LiteTubeApp.KEY_LAST_CRASH).apply();
            new AlertDialog.Builder(this)
                    .setTitle("Player Error Details")
                    .setMessage(crash)
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        String lastStep = sp.getString(LiteTubeApp.KEY_LAST_STEP, null);
        boolean clean = sp.getBoolean(LiteTubeApp.KEY_PLAYER_EXITED_CLEAN, true);
        if (!TextUtils.isEmpty(lastStep) && !clean) {
            sp.edit().remove(LiteTubeApp.KEY_LAST_STEP)
                    .putBoolean(LiteTubeApp.KEY_PLAYER_EXITED_CLEAN, true)
                    .apply();
            new AlertDialog.Builder(this)
                    .setTitle("Player Stopped At Step")
                    .setMessage(lastStep)
                    .setPositiveButton("OK", null)
                    .show();
        }
    }

    @Override
    public void onBackPressed() {
        confirmExit();
    }
}
