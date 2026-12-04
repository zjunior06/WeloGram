package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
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
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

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

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class WelogramSocialActivity extends BaseFragment implements MainTabsActivity.TabFragmentDelegate {
    private final boolean mainTab;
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
            content.addView(action(R.string.WeloGramSocialLogin, () ->
                    WelogramSocialSession.login(context, currentAccount, success -> {
                        if (!isFinished && success) refresh();
                        else if (!isFinished) notice(R.string.WeloGramSocialLoginFailed);
                    })));
        } else {
            content.addView(action(postId == null ? R.string.WeloGramSocialPublish : R.string.WeloGramSocialComment,
                    () -> compose(postId == null ? "social:publish" : "social:comment", postId)));
        }
        loadPage();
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
        JSONObject original = entry.optJSONObject("original");
        if (original != null) {
            LinearLayout quote = new LinearLayout(context);
            quote.setOrientation(LinearLayout.VERTICAL);
            quote.setPadding(dp(10), dp(8), dp(10), dp(8));
            quote.setBackground(Theme.createRoundRectDrawable(dp(10), getThemedColor(Theme.key_windowBackgroundGray)));
            addAuthor(quote, original.optJSONObject("author"));
            quote.addView(text(original.optString("body", ""), 14, Theme.key_windowBackgroundWhiteBlackText));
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
            }
        }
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
