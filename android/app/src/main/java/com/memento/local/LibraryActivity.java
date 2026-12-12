package com.memento.local;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.memento.local.data.MemoryModels;
import com.memento.local.data.SqliteMemoryRepository;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Native Memory Library Activity:
 * - Searchable two-column Caro Places grid with real saved covers & hierarchy.
 * - Searchable Objects tab with latest confirmed placement, real photos only,
 *   full dated placement history, manual Remember/Teach dialogs, and explicit
 *   confirmation before every deletion.
 */
public final class LibraryActivity extends Activity {
    private SqliteMemoryRepository repository;
    private boolean showingPlaces = true;
    private String searchQuery = "";

    private Button placesTabBtn;
    private Button objectsTabBtn;
    private LinearLayout listContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        repository = SqliteMemoryRepository.getInstance(this);
        buildUi();

        String openObjId = getIntent().getStringExtra("open_object_id");
        if (openObjId != null && !openObjId.isEmpty()) {
            showingPlaces = false;
            renderContent();
            showObjectDetailDialog(openObjId);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderContent();
    }

    private void buildUi() {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setBackgroundColor(UiKit.BG);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        int pad = UiKit.dp(this, 16);
        header.setPadding(pad, UiKit.dp(this, 18), pad, UiKit.dp(this, 10));

        Button backBtn = UiKit.chipButton(this, "← Home", false);
        backBtn.setOnClickListener(v -> finish());
        header.addView(backBtn);

        TextView title = UiKit.title(this, "Library", 20);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = UiKit.dp(this, 12);
        header.addView(title, tlp);

        Button addBtn = UiKit.primaryButton(this, "+ Add");
        addBtn.setOnClickListener(v -> {
            if (showingPlaces) showCreatePlaceDialog();
            else showRecordPlacementDialog(null, null);
        });
        header.addView(addBtn);
        outer.addView(header);

        // Search input
        LinearLayout searchWrap = new LinearLayout(this);
        searchWrap.setOrientation(LinearLayout.VERTICAL);
        searchWrap.setPadding(pad, 0, pad, UiKit.dp(this, 10));

        EditText searchInput = UiKit.input(this, "Search places, objects, aliases…");
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                renderContent();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        searchWrap.addView(searchInput);

        // Tabs row: Places (two-column Caro) | Objects (Recall/History)
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        placesTabBtn = UiKit.chipButton(this, "Places", true);
        objectsTabBtn = UiKit.chipButton(this, "Objects", false);
        placesTabBtn.setOnClickListener(v -> {
            showingPlaces = true;
            renderContent();
        });
        objectsTabBtn.setOnClickListener(v -> {
            showingPlaces = false;
            renderContent();
        });

        LinearLayout.LayoutParams tp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp1.rightMargin = UiKit.dp(this, 6);
        LinearLayout.LayoutParams tp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tp2.leftMargin = UiKit.dp(this, 6);
        tabs.addView(placesTabBtn, tp1);
        tabs.addView(objectsTabBtn, tp2);
        searchWrap.addView(tabs, UiKit.matchWrap(10, this));
        outer.addView(searchWrap);

        // Scrollable content area
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(pad, UiKit.dp(this, 4), pad, UiKit.dp(this, 32));
        scroll.addView(listContainer);
        outer.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(outer);
    }

    private void renderContent() {
        if (listContainer == null) return;
        listContainer.removeAllViews();

        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        placesTabBtn.setText("Places (" + snap.locations.size() + ")");
        placesTabBtn.setBackground(UiKit.rounded(
                showingPlaces ? UiKit.EMBER_DARK : UiKit.CARD_SUNKEN,
                showingPlaces ? UiKit.EMBER : UiKit.BORDER, 20, this));
        placesTabBtn.setTextColor(showingPlaces ? UiKit.EMBER : UiKit.INK_SOFT);

        objectsTabBtn.setText("Objects (" + snap.objects.size() + ")");
        objectsTabBtn.setBackground(UiKit.rounded(
                !showingPlaces ? UiKit.EMBER_DARK : UiKit.CARD_SUNKEN,
                !showingPlaces ? UiKit.EMBER : UiKit.BORDER, 20, this));
        objectsTabBtn.setTextColor(!showingPlaces ? UiKit.EMBER : UiKit.INK_SOFT);

        if (showingPlaces) {
            renderTwoColumnPlaces(snap);
        } else {
            renderObjectsList(snap);
        }
    }

    /** Authentic native Caro two-column Places grid with real saved covers & hierarchy. */
    private void renderTwoColumnPlaces(MemoryModels.MemorySnapshot snap) {
        List<MemoryModels.LocationNode> nodes = snap.flattenLocations();
        List<MemoryModels.LocationNode> filtered = new ArrayList<>();
        for (MemoryModels.LocationNode node : nodes) {
            if (searchQuery.isEmpty()
                    || node.location.name.toLowerCase(Locale.ROOT).contains(searchQuery)
                    || node.path.toLowerCase(Locale.ROOT).contains(searchQuery)
                    || node.location.kind.label.toLowerCase(Locale.ROOT).contains(searchQuery)) {
                filtered.add(node);
            }
        }

        if (filtered.isEmpty()) {
            LinearLayout empty = UiKit.card(this);
            empty.addView(UiKit.body(
                    this,
                    searchQuery.isEmpty()
                            ? "No places saved yet. Tap \"+ Add\" or teach a place with voice."
                            : "No places match \"" + searchQuery + "\"."));
            listContainer.addView(empty, UiKit.matchWrap(8, this));
            return;
        }

        for (int i = 0; i < filtered.size(); i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            View leftCard = buildPlaceGridCard(snap, filtered.get(i));
            LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            lpLeft.rightMargin = UiKit.dp(this, 6);
            row.addView(leftCard, lpLeft);

            if (i + 1 < filtered.size()) {
                View rightCard = buildPlaceGridCard(snap, filtered.get(i + 1));
                LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
                lpRight.leftMargin = UiKit.dp(this, 6);
                row.addView(rightCard, lpRight);
            } else {
                View blank = new View(this);
                LinearLayout.LayoutParams lpBlank = new LinearLayout.LayoutParams(0, 1, 1f);
                lpBlank.leftMargin = UiKit.dp(this, 6);
                row.addView(blank, lpBlank);
            }
            listContainer.addView(row, UiKit.matchWrap(12, this));
        }
    }

    private View buildPlaceGridCard(MemoryModels.MemorySnapshot snap, MemoryModels.LocationNode node) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiKit.rounded(UiKit.CARD, UiKit.BORDER, 16, this));
        card.setClipToOutline(true);
        card.setOnClickListener(v -> showPlaceDetailDialog(node.location.id));

        // Top visual stage: real user-confirmed cover or latest confirmed placement photo at this exact place
        FrameLayout media = new FrameLayout(this);
        media.setBackgroundColor(UiKit.CARD_SUNKEN);
        MemoryModels.PhotoContext photo = snap.effectivePlacePhoto(node.location.id);
        Bitmap bmp = photo == null ? null : repository.getPhotoStore().decodeBitmap(photo.fileName);
        if (bmp != null) {
            ImageView img = new ImageView(this);
            img.setImageBitmap(bmp);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            media.addView(img, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            TextView badge = UiKit.badge(
                    this,
                    node.location.cover != null ? "Cover" : "Confirmed photo",
                    UiKit.INK,
                    0xB8171310);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            blp.setMargins(UiKit.dp(this, 8), UiKit.dp(this, 8), 0, 0);
            media.addView(badge, blp);
        } else {
            TextView placeholder = UiKit.muted(this, node.location.kind.label);
            placeholder.setGravity(Gravity.CENTER);
            media.addView(placeholder, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        card.addView(media, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 126)));

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 12);
        meta.setPadding(p, p, p, p);

        meta.addView(UiKit.title(this, node.location.name, 15));
        if (node.depth > 0) {
            meta.addView(UiKit.muted(this, node.path), UiKit.matchWrap(2, this));
        }
        int itemCount = snap.countObjectsCurrentlyAt(node.location.id);
        int childCount = snap.childLocations(node.location.id).size();
        meta.addView(
                UiKit.muted(this, itemCount + " item(s) · " + childCount + " sub-place(s)"),
                UiKit.matchWrap(4, this));
        card.addView(meta);
        return card;
    }

    private void renderObjectsList(MemoryModels.MemorySnapshot snap) {
        List<MemoryModels.ObjectRecord> filtered = new ArrayList<>();
        for (MemoryModels.ObjectRecord obj : snap.objects) {
            boolean matches = searchQuery.isEmpty()
                    || obj.name.toLowerCase(Locale.ROOT).contains(searchQuery);
            if (!matches) {
                for (String alias : obj.aliases) {
                    if (alias.toLowerCase(Locale.ROOT).contains(searchQuery)) {
                        matches = true;
                        break;
                    }
                }
            }
            if (!matches) {
                MemoryModels.PlacementRecord latest = snap.latestPlacement(obj.id);
                if (latest != null && snap.locationPath(latest.locationId).toLowerCase(Locale.ROOT).contains(searchQuery)) {
                    matches = true;
                }
            }
            if (matches) filtered.add(obj);
        }

        if (filtered.isEmpty()) {
            LinearLayout empty = UiKit.card(this);
            empty.addView(UiKit.body(
                    this,
                    searchQuery.isEmpty()
                            ? "No objects recorded yet. Tap \"+ Add\" or tell your assistant where you left something."
                            : "No saved items match \"" + searchQuery + "\"."));
            listContainer.addView(empty, UiKit.matchWrap(8, this));
            return;
        }

        for (MemoryModels.ObjectRecord obj : filtered) {
            MemoryModels.PlacementRecord latest = snap.latestPlacement(obj.id);
            LinearLayout row = UiKit.card(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setOnClickListener(v -> showObjectDetailDialog(obj.id));

            if (latest != null && latest.photo != null) {
                Bitmap bmp = repository.getPhotoStore().decodeBitmap(latest.photo.fileName);
                if (bmp != null) {
                    ImageView thumb = new ImageView(this);
                    thumb.setImageBitmap(bmp);
                    thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                            UiKit.dp(this, 56), UiKit.dp(this, 56));
                    tlp.rightMargin = UiKit.dp(this, 12);
                    row.addView(thumb, tlp);
                }
            }

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.addView(UiKit.title(this, obj.name, 16));
            if (latest != null) {
                col.addView(UiKit.body(this, snap.locationPath(latest.locationId)), UiKit.matchWrap(2, this));
                col.addView(
                        UiKit.muted(this, "Last confirmed " + UiKit.formatTimestamp(latest.recordedAt)),
                        UiKit.matchWrap(2, this));
            } else {
                col.addView(UiKit.muted(this, "No confirmed placement yet"), UiKit.matchWrap(2, this));
            }
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            listContainer.addView(row, UiKit.matchWrap(10, this));
        }
    }

    private void showPlaceDetailDialog(String locationId) {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        MemoryModels.LocationRecord loc = snap.findLocation(locationId);
        if (loc == null) return;

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 18);
        body.setPadding(p, p, p, p);

        body.addView(UiKit.eyebrow(this, loc.kind.label));
        body.addView(UiKit.body(this, "Path: " + snap.locationPath(loc.id)), UiKit.matchWrap(4, this));

        MemoryModels.PhotoContext photo = snap.effectivePlacePhoto(loc.id);
        if (photo != null) {
            Bitmap bmp = repository.getPhotoStore().decodeBitmap(photo.fileName);
            if (bmp != null) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(bmp);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 160));
                ilp.topMargin = UiKit.dp(this, 10);
                body.addView(iv, ilp);
                body.addView(
                        UiKit.muted(this, "User-confirmed photo · " + UiKit.formatTimestamp(photo.capturedAt)),
                        UiKit.matchWrap(4, this));
            }
        }

        // Set as active place
        Button activeBtn = UiKit.secondaryButton(this, "Set as confirmed active place");
        activeBtn.setOnClickListener(v -> {
            AssistantPrefs.setActivePlaceId(this, loc.id, System.currentTimeMillis());
            Toast.makeText(this, "Active place set to " + loc.name, Toast.LENGTH_SHORT).show();
        });
        body.addView(activeBtn, UiKit.matchWrap(12, this));

        // Take cover photo via native Camera2 AssistantActivity
        Button coverBtn = UiKit.secondaryButton(this, loc.cover == null ? "Take cover photo" : "Replace cover photo");
        body.addView(coverBtn, UiKit.matchWrap(8, this));

        // Remove cover photo if present
        Button removeCoverBtn = null;
        if (loc.cover != null) {
            removeCoverBtn = UiKit.secondaryButton(this, "Remove cover photo");
            body.addView(removeCoverBtn, UiKit.matchWrap(8, this));
        }

        // Remember an object here
        Button rememberHereBtn = UiKit.primaryButton(this, "Remember an item here");
        body.addView(rememberHereBtn, UiKit.matchWrap(8, this));

        // Explicit delete place
        Button deleteBtn = UiKit.dangerButton(this, "Delete place");
        body.addView(deleteBtn, UiKit.matchWrap(12, this));

        scroll.addView(body);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(loc.name)
                .setView(scroll)
                .setNegativeButton("Close", null)
                .create();

        coverBtn.setOnClickListener(v -> {
            dialog.dismiss();
            Intent intent = new Intent(this, AssistantActivity.class);
            intent.putExtra(AssistantPrefs.EXTRA_COVER_LOCATION_ID, loc.id);
            startActivity(intent);
        });

        if (removeCoverBtn != null) {
            removeCoverBtn.setOnClickListener(v -> confirmAction(
                    "Remove cover photo?",
                    "This permanently deletes the saved cover image for " + loc.name + ".",
                    () -> {
                        repository.setLocationCover(loc.id, null);
                        dialog.dismiss();
                        renderContent();
                    }));
        }

        rememberHereBtn.setOnClickListener(v -> {
            dialog.dismiss();
            showRecordPlacementDialog(null, loc.id);
        });

        deleteBtn.setOnClickListener(v -> confirmAction(
                "Delete \"" + loc.name + "\"?",
                "This permanently deletes this place, any sub-places inside it, and placements/photos at those places.",
                () -> {
                    repository.deleteLocation(loc.id);
                    String activeId = AssistantPrefs.getActivePlaceId(this);
                    if (activeId != null && repository.loadSnapshot().findLocation(activeId) == null) {
                        AssistantPrefs.clearActivePlace(this);
                    }
                    dialog.dismiss();
                    renderContent();
                }));

        dialog.show();
    }

    private void showObjectDetailDialog(String objectId) {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        MemoryModels.ObjectRecord obj = snap.findObject(objectId);
        if (obj == null) return;
        List<MemoryModels.PlacementRecord> history = snap.objectPlacements(obj.id);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 18);
        body.setPadding(p, p, p, p);

        if (!obj.aliases.isEmpty()) {
            body.addView(UiKit.muted(this, "Aliases: " + String.join(", ", obj.aliases)));
        }

        if (history.isEmpty()) {
            body.addView(UiKit.body(this, "No confirmed placements recorded yet."), UiKit.matchWrap(8, this));
        } else {
            MemoryModels.PlacementRecord latest = history.get(0);
            body.addView(UiKit.eyebrow(this, "Latest confirmed placement"), UiKit.matchWrap(8, this));
            body.addView(UiKit.title(this, snap.locationPath(latest.locationId), 17), UiKit.matchWrap(4, this));
            body.addView(
                    UiKit.muted(this, "Confirmed " + UiKit.formatTimestamp(latest.recordedAt)
                            + " · via " + latest.provenance
                            + "\nMemento records what you confirmed and does not verify where it is right now."),
                    UiKit.matchWrap(4, this));

            if (latest.photo != null) {
                Bitmap bmp = repository.getPhotoStore().decodeBitmap(latest.photo.fileName);
                if (bmp != null) {
                    ImageView iv = new ImageView(this);
                    iv.setImageBitmap(bmp);
                    iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 160));
                    ilp.topMargin = UiKit.dp(this, 8);
                    body.addView(iv, ilp);
                    body.addView(
                            UiKit.muted(this, "User-confirmed photo from " + UiKit.formatTimestamp(latest.photo.capturedAt)),
                            UiKit.matchWrap(4, this));
                }
            }
        }

        Button newLocBtn = UiKit.primaryButton(this, "Record new location");
        body.addView(newLocBtn, UiKit.matchWrap(14, this));

        body.addView(UiKit.eyebrow(this, "Placement history (" + history.size() + ")"), UiKit.matchWrap(16, this));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(obj.name)
                .setView(scroll)
                .setNegativeButton("Close", null)
                .create();

        for (MemoryModels.PlacementRecord entry : history) {
            LinearLayout hRow = UiKit.card(this);
            hRow.addView(UiKit.body(this, snap.locationPath(entry.locationId)));
            String meta = UiKit.formatTimestamp(entry.recordedAt) + " · " + entry.provenance
                    + (entry.note.isEmpty() ? "" : " · " + entry.note);
            hRow.addView(UiKit.muted(this, meta), UiKit.matchWrap(2, this));

            Button delEntry = UiKit.chipButton(this, "Delete this entry", false);
            delEntry.setOnClickListener(v -> confirmAction(
                    "Delete this placement entry?",
                    "Removes this single historical entry and any attached photo.",
                    () -> {
                        repository.deletePlacement(entry.id);
                        dialog.dismiss();
                        renderContent();
                        showObjectDetailDialog(obj.id);
                    }));
            hRow.addView(delEntry, UiKit.matchWrap(6, this));
            body.addView(hRow, UiKit.matchWrap(8, this));
        }

        Button forgetBtn = UiKit.dangerButton(this, "Forget \"" + obj.name + "\"");
        forgetBtn.setOnClickListener(v -> confirmAction(
                "Forget \"" + obj.name + "\"?",
                "Permanently deletes this object, all its placement history, and attached photos.",
                () -> {
                    repository.deleteObject(obj.id);
                    dialog.dismiss();
                    renderContent();
                }));
        body.addView(forgetBtn, UiKit.matchWrap(14, this));

        newLocBtn.setOnClickListener(v -> {
            dialog.dismiss();
            showRecordPlacementDialog(obj, null);
        });

        scroll.addView(body);
        dialog.show();
    }

    private void showCreatePlaceDialog() {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        List<MemoryModels.LocationNode> nodes = snap.flattenLocations();

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 18);
        wrap.setPadding(p, p, p, p);

        EditText nameInput = UiKit.input(this, "Place name (e.g., Study Table)");
        wrap.addView(nameInput);

        wrap.addView(UiKit.muted(this, "Parent place (optional)"), UiKit.matchWrap(10, this));
        Spinner parentSpinner = new Spinner(this);
        List<String> parentLabels = new ArrayList<>();
        parentLabels.add("Top-level place (no parent)");
        for (MemoryModels.LocationNode node : nodes) parentLabels.add(node.path);
        parentSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, parentLabels));
        wrap.addView(parentSpinner, UiKit.matchWrap(4, this));

        wrap.addView(UiKit.muted(this, "Kind"), UiKit.matchWrap(10, this));
        Spinner kindSpinner = new Spinner(this);
        MemoryModels.LocationKind[] kinds = MemoryModels.LocationKind.values();
        String[] kindLabels = new String[kinds.length];
        for (int i = 0; i < kinds.length; i++) kindLabels[i] = kinds[i].label;
        kindSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, kindLabels));
        wrap.addView(kindSpinner, UiKit.matchWrap(4, this));

        new AlertDialog.Builder(this)
                .setTitle("Teach a place")
                .setView(wrap)
                .setPositiveButton("Save place", (d, w) -> {
                    try {
                        int parentIdx = parentSpinner.getSelectedItemPosition();
                        String parentId = parentIdx == 0 ? null : nodes.get(parentIdx - 1).location.id;
                        MemoryModels.LocationKind kind = kinds[kindSpinner.getSelectedItemPosition()];
                        repository.createLocation(nameInput.getText().toString(), kind, parentId, null);
                        renderContent();
                    } catch (Exception err) {
                        Toast.makeText(this, err.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showRecordPlacementDialog(MemoryModels.ObjectRecord existingObj, String preselectedLocationId) {
        MemoryModels.MemorySnapshot snap = repository.loadSnapshot();
        List<MemoryModels.LocationNode> nodes = snap.flattenLocations();
        if (nodes.isEmpty()) {
            Toast.makeText(this, "Teach at least one place first.", Toast.LENGTH_SHORT).show();
            showCreatePlaceDialog();
            return;
        }

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        int p = UiKit.dp(this, 18);
        wrap.setPadding(p, p, p, p);

        EditText objInput = UiKit.input(this, "Object name (e.g., Keys)");
        if (existingObj != null) objInput.setText(existingObj.name);
        wrap.addView(objInput);

        wrap.addView(UiKit.muted(this, "Confirmed place"), UiKit.matchWrap(10, this));
        Spinner locSpinner = new Spinner(this);
        List<String> locLabels = new ArrayList<>();
        int selectedIdx = 0;
        for (int i = 0; i < nodes.size(); i++) {
            locLabels.add(nodes.get(i).path);
            if (preselectedLocationId != null && preselectedLocationId.equals(nodes.get(i).location.id)) {
                selectedIdx = i;
            }
        }
        locSpinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, locLabels));
        locSpinner.setSelection(selectedIdx);
        wrap.addView(locSpinner, UiKit.matchWrap(4, this));

        EditText noteInput = UiKit.input(this, "Optional note (e.g., behind notebook)");
        wrap.addView(noteInput, UiKit.matchWrap(10, this));

        EditText aliasInput = UiKit.input(this, "Optional aliases (comma-separated)");
        wrap.addView(aliasInput, UiKit.matchWrap(10, this));

        new AlertDialog.Builder(this)
                .setTitle("Remember placement")
                .setView(wrap)
                .setPositiveButton("Confirm & Save", (d, w) -> {
                    try {
                        String locId = nodes.get(locSpinner.getSelectedItemPosition()).location.id;
                        List<String> aliases = aliasInput.getText().toString().trim().isEmpty()
                                ? null
                                : Arrays.asList(aliasInput.getText().toString().split(","));
                        repository.recordPlacement(
                                objInput.getText().toString(),
                                existingObj == null ? null : existingObj.id,
                                aliases,
                                locId,
                                noteInput.getText().toString(),
                                "form",
                                null);
                        renderContent();
                    } catch (Exception err) {
                        Toast.makeText(this, err.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void confirmAction(String title, String message, Runnable onConfirmed) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Delete", (d, w) -> onConfirmed.run())
                .setNegativeButton("Cancel", null)
                .show();
    }
}
