package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.ActivityNotFoundException;
import android.content.res.AssetFileDescriptor;
import android.net.Uri;
import android.graphics.Typeface;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.core.view.ViewCompat;

import com.google.firebase.firestore.ListenerRegistration;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.WeloGramBadges;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WelogramSocialActivity extends BaseFragment implements MainTabsActivity.TabFragmentDelegate {
    private static final int PICK_MEDIA = 19741;
    private static final String[] REACTIONS = {"❤️", "👍", "🔥", "🥰", "👏", "😁", "🤔", "😱", "😢", "🎉"};
    private static WeakReference<WelogramSocialActivity> mediaPicker;
    private final boolean mainTab;
    private AlertDialog postComposer;
    private TextView attachmentLabel;
    private Uri attachment;
    private String attachmentType;
    private final Map<Long, List<ImageView>> badgeViews = new HashMap<>();
    private final Map<Long, Boolean> badgeVisibility = new HashMap<>();
    private final Map<Long, ListenerRegistration> badgeListeners = new HashMap<>();
    private Context context;
    private LinearLayout content;
    private ScrollView scroll;
    private String postId;
    private String cursor;
    private boolean busy;
    private boolean resumed;
    private int generation;

    public WelogramSocialActivity(int account) {
        this(account, false);
    }

    WelogramSocialActivity(int account, boolean mainTab) {
        currentAccount = account;
        this.mainTab = mainTab;
    }

    @Override
    public View createView(Context context) {
        this.context = context;
        actionBar.setTitle(label(postId == null ? R.string.WeloGramSocialTitle : R.string.WeloGramSocialComments));
        updateBackButton();
        actionBar.createMenu().addItem(1, R.drawable.msg_download).setContentDescription(label(R.string.WeloGramFeedRefresh));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1 && postId != null) {
                    openFeed();
                } else if (id == -1) {
                    finishFragment();
                } else if (id == 1) {
                    refresh();
                }
            }
        });

        scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(content);
        fragmentView = scroll;
        if (mainTab) {
            FrameLayout root = new FrameLayout(context);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            params.topMargin = ActionBar.getCurrentActionBarHeight() + AndroidUtilities.statusBarHeight;
            root.addView(scroll, params);
            ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
                int bottom = AndroidUtilities.getDefaultWindowInsets(insets, false).bottom;
                content.setPadding(dp(16), dp(12), dp(16),
                        bottom + dp(24 + DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS));
                return insets;
            });
            content.setPadding(dp(16), dp(12), dp(16), dp(24 + DialogsActivity.MAIN_TABS_HEIGHT_WITH_MARGINS));
            fragmentView = root;
        }
        refresh();
        return fragmentView;
    }

    @Override
    public boolean canParentTabsSlide(MotionEvent event, boolean forward) {
        return mainTab && forward && postId == null;
    }

    @Override
    public void onParentScrollToTop() {
        scroll.smoothScrollTo(0, 0);
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (postId != null) {
            if (invoked) openFeed();
            return false;
        }
        return super.onBackPressed(invoked);
    }

    private void updateBackButton() {
        actionBar.setBackButtonImage(!mainTab || postId != null ? R.drawable.ic_ab_back : 0);
    }

    @Override
    public void onResume() {
        super.onResume();
        resumed = true;
        startBadges();
    }

    @Override
    public void onPause() {
        resumed = false;
        stopBadges();
        super.onPause();
    }

    @Override
    public void onFragmentDestroy() {
        generation++;
        if (mediaPicker != null && mediaPicker.get() == this) mediaPicker = null;
        stopBadges();
        badgeViews.clear();
        badgeVisibility.clear();
        super.onFragmentDestroy();
    }

    private void openFeed() {
        postId = null;
        updateBackButton();
        actionBar.setTitle(label(R.string.WeloGramSocialTitle));
        refresh();
    }

    private void refresh() {
        generation++;
        busy = false;
        cursor = null;
        stopBadges();
        badgeViews.clear();
        badgeVisibility.clear();
        content.removeAllViews();
        scroll.scrollTo(0, 0);
        if (!WelogramSocialSession.isSignedIn(currentAccount)) {
            addNotice(R.string.WeloGramSocialLoginInfo);
            content.addView(action(R.string.WeloGramSocialLogin, this::signIn));
        } else {
            content.addView(action(postId == null ? R.string.WeloGramSocialPublish : R.string.WeloGramSocialComment,
                    () -> compose(postId == null ? "social:publish" : "social:comment", postId)));
        }
        loadPage();
    }

    private void signIn() {
        WelogramSocialSession.login(context, currentAccount, status -> {
            if (isFinished) return;
            switch (status) {
                case SUCCESS:
                    refresh();
                    break;
                case NO_ACCOUNT:
                    notice(R.string.WeloGramSocialLoginNoAccount);
                    break;
                case AUTHORIZATION_FAILED:
                    notice(R.string.WeloGramSocialLoginAuthorizationFailed);
                    break;
                case SESSION_EXPIRED:
                    notice(R.string.WeloGramSocialLoginExpired);
                    break;
                case ACCOUNT_MISMATCH:
                    notice(R.string.WeloGramSocialLoginAccountMismatch);
                    break;
                case VALIDATION_FAILED:
                    notice(R.string.WeloGramSocialLoginFailed);
                    break;
            }
        });
    }

    private void loadPage() {
        if (busy) return;
        busy = true;
        int requestGeneration = generation;
        JSONObject args = data("paginationOpts", data("numItems", 20, "cursor", cursor == null ? JSONObject.NULL : cursor));
        if (postId != null) {
            put(args, "postId", postId);
        }
        WelogramSocialSession.call(currentAccount, false, postId == null ? "social:list" : "social:comments", args, response -> {
            if (isFinished || requestGeneration != generation) return;
            busy = false;
            if (!success(response) || response.optJSONObject("value") == null) {
                addNotice(R.string.WeloGramSocialError);
                return;
            }
            JSONObject result = response.optJSONObject("value");
            JSONArray page = result.optJSONArray("page");
            if (page == null || page.length() == 0) {
                if (cursor == null) addNotice(R.string.WeloGramSocialEmpty);
            } else {
                for (int i = 0; i < page.length(); i++) {
                    JSONObject entry = page.optJSONObject(i);
                    if (entry != null) addEntry(entry);
                }
            }
            cursor = result.optBoolean("isDone", true) ? null : result.optString("continueCursor", null);
            if (!TextUtils.isEmpty(cursor)) {
                TextView more = action(R.string.WeloGramSocialMore, null);
                more.setOnClickListener(view -> {
                    content.removeView(more);
                    loadPage();
                });
                content.addView(more);
            }
            startBadges();
        });
    }

    private void addEntry(JSONObject entry) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        card.setBackground(Theme.createRoundRectDrawable(dp(16), getThemedColor(Theme.key_windowBackgroundWhite)));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(10);
        content.addView(card, cardParams);
        if ("repost".equals(entry.optString("kind"))) {
            card.addView(text(label(R.string.WeloGramSocialReposted), 12, Theme.key_windowBackgroundWhiteGrayText));
        } else if ("quote".equals(entry.optString("kind"))) {
            card.addView(text(label(R.string.WeloGramSocialQuoted), 12, Theme.key_windowBackgroundWhiteGrayText));
        }
        addAuthor(card, entry.optJSONObject("author"));
        long created = entry.optLong("createdAt");
        if (created > 0) {
            card.addView(text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(created)),
                    12, Theme.key_windowBackgroundWhiteGrayText));
        }
        String body = entry.optString("body", "");
        if (!body.isEmpty()) {
            TextView message = text(body, 16, Theme.key_windowBackgroundWhiteBlackText);
            message.setPadding(0, dp(7), 0, dp(7));
            card.addView(message);
        }
        addMedia(card, entry.optJSONObject("media"));
        JSONObject original = entry.optJSONObject("original");
        if (original != null) {
            LinearLayout quote = new LinearLayout(context);
            quote.setOrientation(LinearLayout.VERTICAL);
            quote.setPadding(dp(10), dp(8), dp(10), dp(8));
            quote.setBackground(Theme.createRoundRectDrawable(dp(10), getThemedColor(Theme.key_windowBackgroundGray)));
            addAuthor(quote, original.optJSONObject("author"));
            quote.addView(text(original.optString("body", ""), 14, Theme.key_windowBackgroundWhiteBlackText));
            addMedia(quote, original.optJSONObject("media"));
            card.addView(quote);
        }
        if (postId == null) {
            String id = entry.optString("id");
            if (!id.isEmpty()) {
                LinearLayout actions = new LinearLayout(context);
                actions.setOrientation(LinearLayout.HORIZONTAL);
                addPostAction(actions, R.string.WeloGramSocialComments, () -> {
                    postId = id;
                    updateBackButton();
                    actionBar.setTitle(label(R.string.WeloGramSocialComments));
                    refresh();
                });
                if (WelogramSocialSession.isSignedIn(currentAccount)) {
                    addPostAction(actions, R.string.WeloGramSocialRepost, () ->
                            mutate("social:repost", data("postId", id)));
                    addPostAction(actions, R.string.WeloGramSocialQuote, () -> compose("social:repost", id));
                }
                card.addView(actions);
                addReactions(card, id, entry);
            }
        }
    }

    private void addMedia(LinearLayout card, JSONObject media) {
        if (media == null) return;
        String url = media.optString("url");
        Uri uri = Uri.parse(url);
        if (!"https".equals(uri.getScheme()) || !"curious-magpie-309.convex.cloud".equals(uri.getHost())) return;
        if ("image".equals(media.optString("kind"))) {
            BackupImageView preview = new BackupImageView(context);
            preview.setImage(url, "320_240", (android.graphics.drawable.Drawable) null);
            preview.setContentDescription(label(R.string.WeloGramSocialImage));
            preview.setOnClickListener(view -> {
                BackupImageView full = new BackupImageView(context);
                full.setImage(url, "700_520", (android.graphics.drawable.Drawable) null);
                FrameLayout frame = mediaFrame(full, 300);
                showDialog(new AlertDialog.Builder(context, getResourceProvider())
                        .setView(frame).setPositiveButton(context.getString(android.R.string.ok), null).create());
            });
            card.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200)));
        } else {
            card.addView(action(R.string.WeloGramSocialPlayVideo, () -> playVideo(uri)));
        }
    }

    private FrameLayout mediaFrame(View media, int height) {
        FrameLayout frame = new FrameLayout(context);
        frame.addView(media, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(height), Gravity.CENTER));
        return frame;
    }

    private void playVideo(Uri uri) {
        VideoView video = new VideoView(context);
        MediaController controls = new MediaController(context);
        video.setMediaController(controls);
        video.setOnErrorListener((player, what, extra) -> {
            notice(R.string.WeloGramSocialError);
            return true;
        });
        AlertDialog dialog = new AlertDialog.Builder(context, getResourceProvider())
                .setView(mediaFrame(video, 260))
                .setPositiveButton(context.getString(android.R.string.ok), null).create();
        if (showDialog(dialog, dismissed -> {
            controls.hide();
            video.stopPlayback();
        }) != null) {
            video.setVideoURI(uri);
            video.start();
        }
    }

    private void addReactions(LinearLayout card, String id, JSONObject initial) {
        TextView summary = text("", 15, Theme.key_windowBackgroundWhiteGrayText);
        card.addView(summary);
        LinearLayout buttons = new LinearLayout(context);
        TextView like = action(R.string.WeloGramSocialLike, null);
        TextView picker = action(R.string.WeloGramSocialReact, null);
        buttons.addView(like, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        buttons.addView(picker, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(buttons);

        WelogramSocialSession.Result render = state -> {
            JSONArray counts = state.optJSONArray("reactions");
            StringBuilder line = new StringBuilder();
            if (counts != null) {
                for (int i = 0; i < counts.length(); i++) {
                    JSONObject count = counts.optJSONObject(i);
                    if (count == null) continue;
                    if (line.length() > 0) line.append("   ");
                    line.append(count.optString("emoji")).append(' ').append(count.optInt("count"));
                }
            }
            summary.setText(line);
            summary.setVisibility(line.length() == 0 ? View.GONE : View.VISIBLE);
            String current = state.isNull("myReaction") ? "" : state.optString("myReaction");
            like.setText(label(REACTIONS[0].equals(current) ? R.string.WeloGramSocialUnlike : R.string.WeloGramSocialLike));
            like.setOnClickListener(view -> sendReaction(id, REACTIONS[0], current, like, picker, summary));
            picker.setOnClickListener(view -> {
                if (!WelogramSocialSession.isSignedIn(currentAccount)) {
                    signIn();
                    return;
                }
                showDialog(new AlertDialog.Builder(context, getResourceProvider())
                        .setTitle(label(R.string.WeloGramSocialReact))
                        .setItems(REACTIONS, (dialog, index) -> sendReaction(id, REACTIONS[index], current, like, picker, summary))
                        .setNegativeButton(context.getString(android.R.string.cancel), null).create());
            });
        };
        // Keep the same views when the server returns the new selection and counts.
        summary.setTag(render);
        render.complete(initial);
    }

    private void sendReaction(String id, String emoji, String current, TextView like, TextView picker, TextView summary) {
        if (!WelogramSocialSession.isSignedIn(currentAccount)) {
            signIn();
            return;
        }
        like.setEnabled(false);
        picker.setEnabled(false);
        WelogramSocialSession.call(currentAccount, true, "social:react",
                data("postId", id, "emoji",
                        emoji.equals(current) ? JSONObject.NULL : emoji), response -> {
                    like.setEnabled(true);
                    picker.setEnabled(true);
                    if (!success(response) || response.optJSONObject("value") == null) {
                        if (!isFinished) notice(R.string.WeloGramSocialError);
                        return;
                    }
                    ((WelogramSocialSession.Result) summary.getTag()).complete(response.optJSONObject("value"));
                });
    }

    private void addAuthor(LinearLayout parent, JSONObject author) {
        if (author == null) return;
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = text(author.optString("name"), 16, Theme.key_windowBackgroundWhiteBlackText);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        long telegramId = author.optLong("telegramId");
        if (telegramId > 0) {
            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.welogram_verified);
            icon.setColorFilter(getThemedColor(Theme.key_windowBackgroundWhiteBlueText4));
            icon.setContentDescription(label(R.string.WeloGramVerified));
            icon.setVisibility(Boolean.TRUE.equals(badgeVisibility.get(telegramId)) ? View.VISIBLE : View.GONE);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(17), dp(17));
            params.setMarginStart(dp(5));
            row.addView(icon, params);
            badgeViews.computeIfAbsent(telegramId, ignored -> new ArrayList<>()).add(icon);
        }
        parent.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void startBadges() {
        if (!resumed) return;
        for (long id : badgeViews.keySet()) {
            if (badgeListeners.containsKey(id)) continue;
            badgeListeners.put(id, WeloGramBadges.observe("user", id, badge -> {
                badgeVisibility.put(id, badge != null);
                List<ImageView> views = badgeViews.get(id);
                if (views != null) {
                    for (ImageView icon : views) icon.setVisibility(badge == null ? View.GONE : View.VISIBLE);
                }
            }));
        }
    }

    private void stopBadges() {
        for (ListenerRegistration registration : badgeListeners.values()) registration.remove();
        badgeListeners.clear();
    }

    private void compose(String path, String target) {
        if (busy || getParentActivity() == null) return;
        if (target == null) {
            composePost();
            return;
        }
        boolean quote = "social:repost".equals(path);
        EditText input = new EditText(context);
        input.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        input.setHintTextColor(getThemedColor(Theme.key_windowBackgroundWhiteHintText));
        input.setHint(R.string.WeloGramSocialWrite);
        input.setMinLines(2);
        input.setMaxLines(6);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(target == null ? 2000 : 1000)});
        LinearLayout form = new LinearLayout(context);
        form.setPadding(dp(20), 0, dp(20), 0);
        form.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        showDialog(new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(label(quote ? R.string.WeloGramSocialQuote : target == null ? R.string.WeloGramSocialPublish : R.string.WeloGramSocialComment))
                .setView(form)
                .setNegativeButton(context.getString(android.R.string.cancel), null)
                .setPositiveButton(label(R.string.WeloGramSocialSend), (dialog, which) -> {
                    String body = input.getText().toString().trim();
                    if (body.isEmpty()) {
                        notice(R.string.WeloGramSocialWrite);
                        return;
                    }
                    JSONObject args = data(quote ? "comment" : "body", body);
                    if (target != null) put(args, "postId", target);
                    mutate(path, args);
                }).create());
    }

    private void composePost() {
        EditText input = new EditText(context);
        input.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        input.setHintTextColor(getThemedColor(Theme.key_windowBackgroundWhiteHintText));
        input.setHint(R.string.WeloGramSocialWrite);
        input.setMinLines(2);
        input.setMaxLines(6);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2000)});
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), 0, dp(20), 0);
        form.addView(input, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        attachmentLabel = action(R.string.WeloGramSocialAttach, this::pickMedia);
        form.addView(attachmentLabel);
        TextView remove = action(R.string.WeloGramSocialRemoveAttachment, () -> {
            attachment = null;
            attachmentType = null;
            attachmentLabel.setText(R.string.WeloGramSocialAttach);
        });
        form.addView(remove);
        attachment = null;
        attachmentType = null;
        AlertDialog dialog = new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(label(R.string.WeloGramSocialPublish))
                .setView(form)
                .setNegativeButton(context.getString(android.R.string.cancel), null)
                .setPositiveButton(label(R.string.WeloGramSocialSend), null).create();
        if (showDialog(dialog, dismissed -> {
            postComposer = null;
            attachmentLabel = null;
            attachment = null;
            attachmentType = null;
            if (mediaPicker != null && mediaPicker.get() == this) mediaPicker = null;
        }) == null) return;
        postComposer = dialog;
        View publish = dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        publish.setOnClickListener(view -> {
            String body = input.getText().toString().trim();
            if (body.isEmpty() && attachment == null) {
                notice(R.string.WeloGramSocialWrite);
                return;
            }
            if (!WelogramSocialSession.isSignedIn(currentAccount)) {
                dialog.dismiss();
                signIn();
                return;
            }
            if (attachment == null) {
                dialog.dismiss();
                mutate("social:publish", data("body", body));
                return;
            }
            publish.setEnabled(false);
            attachmentLabel.setEnabled(false);
            remove.setEnabled(false);
            TextView publishText = (TextView) publish;
            publishText.setText(R.string.WeloGramSocialUploading);
            WelogramSocialSession.upload(context.getApplicationContext(), currentAccount, attachment, attachmentType, body, response -> {
                if (isFinished) return;
                if (success(response)) {
                    if (dialog.isShowing()) dialog.dismiss();
                    refresh();
                } else if (dialog.isShowing()) {
                    publish.setEnabled(true);
                    attachmentLabel.setEnabled(true);
                    remove.setEnabled(true);
                    publishText.setText(R.string.WeloGramSocialSend);
                    notice(R.string.WeloGramSocialUploadError);
                }
            });
        });
    }

    private void pickMedia() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("*/*");
        picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "image/jpeg", "image/png", "image/gif", "image/webp", "video/mp4", "video/webm"
        });
        mediaPicker = new WeakReference<>(this);
        try {
            startActivityForResult(picker, PICK_MEDIA);
        } catch (ActivityNotFoundException error) {
            mediaPicker = null;
            notice(R.string.WeloGramSocialError);
        }
    }

    @Override
    public boolean dismissDialogOnPause(Dialog dialog) {
        if (dialog == postComposer && mediaPicker != null && mediaPicker.get() == this) return false;
        return super.dismissDialogOnPause(dialog);
    }

    static boolean handleMediaResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != PICK_MEDIA) return false;
        WelogramSocialActivity activity = mediaPicker == null ? null : mediaPicker.get();
        mediaPicker = null;
        if (activity != null && activity.attachmentLabel != null && resultCode == Activity.RESULT_OK && data != null) {
            activity.setAttachment(data.getData());
        }
        return true;
    }

    private void setAttachment(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return;
        String type = context.getContentResolver().getType(uri);
        if (type == null || !(type.startsWith("image/") || type.startsWith("video/"))) {
            notice(R.string.WeloGramSocialUploadError);
            return;
        }
        try (AssetFileDescriptor file = context.getContentResolver().openAssetFileDescriptor(uri, "r")) {
            if (file == null || file.getLength() > WelogramSocialSession.MAX_MEDIA_BYTES) {
                notice(R.string.WeloGramSocialUploadError);
                return;
            }
        } catch (IOException | SecurityException error) {
            notice(R.string.WeloGramSocialUploadError);
            return;
        }
        attachment = uri;
        attachmentType = type;
        attachmentLabel.setText(type.startsWith("image/") ? R.string.WeloGramSocialImageAttached : R.string.WeloGramSocialVideoAttached);
    }

    private void mutate(String path, JSONObject args) {
        if (busy) return;
        busy = true;
        int requestGeneration = generation;
        WelogramSocialSession.call(currentAccount, true, path, args, response -> {
            if (isFinished || requestGeneration != generation) return;
            busy = false;
            if (success(response) || !WelogramSocialSession.isSignedIn(currentAccount)) refresh();
            else notice(R.string.WeloGramSocialError);
        });
    }

    private static boolean success(JSONObject value) {
        return value != null && "success".equals(value.optString("status"));
    }

    private void addPostAction(LinearLayout row, int id, Runnable callback) {
        row.addView(action(id, callback), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
    }

    private TextView action(int id, Runnable callback) {
        TextView button = text(label(id), 14, Theme.key_windowBackgroundWhiteBlueText4);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(6), dp(13), dp(6), dp(13));
        button.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector)));
        if (callback != null) button.setOnClickListener(view -> callback.run());
        return button;
    }

    private TextView text(String value, int size, int key) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(getThemedColor(key));
        return text;
    }

    private String label(int id) {
        return context.getString(id);
    }

    private void addNotice(int id) {
        TextView notice = text(label(id), 15, Theme.key_windowBackgroundWhiteGrayText);
        notice.setPadding(dp(8), dp(14), dp(8), dp(14));
        content.addView(notice);
    }

    private void notice(int id) {
        Toast.makeText(context, id, Toast.LENGTH_SHORT).show();
    }

    private static JSONObject data(Object... pairs) {
        JSONObject value = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(value, (String) pairs[i], pairs[i + 1]);
        return value;
    }

    private static void put(JSONObject target, String key, Object value) {
        try {
            target.put(key, value);
        } catch (JSONException error) {
            throw new IllegalArgumentException("Invalid feed argument", error);
        }
    }
}
