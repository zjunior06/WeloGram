package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.firebase.firestore.ListenerRegistration;

import org.json.JSONException;
import org.json.JSONObject;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.WeloGramBadges;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;

public final class WelogramFeedActivity extends BaseFragment {
    private static final int MAX_SOURCES = 10;
    private static final int POSTS_PER_CHANNEL = 8;
    private LinearLayout content;
    private Context context;
    private int requestGeneration;
    private boolean observingBadges;
    private final Map<Long, List<ImageView>> badgeViews = new HashMap<>();
    private final List<ListenerRegistration> badgeListeners = new ArrayList<>();

    public WelogramFeedActivity(int account) {
        currentAccount = account;
    }

    private static SharedPreferences preferences() {
        return ApplicationLoader.applicationContext.getSharedPreferences("welogram-feed", Context.MODE_PRIVATE);
    }

    private static String sourceKey(int account) {
        return "sources_" + UserConfig.getInstance(account).getClientUserId();
    }

    private static Map<Long, String> sources(int account) {
        Map<Long, String> result = new LinkedHashMap<>();
        try {
            JSONObject data = new JSONObject(preferences().getString(sourceKey(account), "{}"));
            Iterator<String> ids = data.keys();
            while (ids.hasNext()) {
                String id = ids.next();
                result.put(Long.parseLong(id), data.getString(id));
            }
        } catch (NumberFormatException | JSONException error) {
            FileLog.e(error);
        }
        return result;
    }

    static boolean isFollowing(int account, long channelId) {
        try {
            return new JSONObject(preferences().getString(sourceKey(account), "{}")).has(Long.toString(channelId));
        } catch (JSONException error) {
            return false;
        }
    }

    static boolean toggleSource(int account, long channelId, String username) {
        String key = sourceKey(account);
        String id = Long.toString(channelId);
        try {
            JSONObject data = new JSONObject(preferences().getString(key, "{}"));
            if (data.has(id)) {
                data.remove(id);
            } else {
                if (data.length() >= MAX_SOURCES || TextUtils.isEmpty(username)) {
                    return false;
                }
                data.put(id, username);
            }
            preferences().edit().putString(key, data.toString()).apply();
            return true;
        } catch (JSONException error) {
            FileLog.e(error);
            return false;
        }
    }

    @Override
    public View createView(Context context) {
        this.context = context;
        actionBar.setTitle(context.getString(R.string.WeloGramFeedTitle));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.createMenu().addItem(1, R.drawable.msg_download)
                .setContentDescription(context.getString(R.string.WeloGramFeedRefresh));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == 1) {
                    refresh();
                }
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(12), dp(16), dp(24));
        scroll.addView(content);
        fragmentView = scroll;
        refresh();
        return scroll;
    }

    @Override
    public void onResume() {
        super.onResume();
        observingBadges = true;
        startBadgeListeners();
    }

    @Override
    public void onPause() {
        observingBadges = false;
        stopBadgeListeners();
        super.onPause();
    }

    @Override
    public void onFragmentDestroy() {
        stopBadgeListeners();
        badgeViews.clear();
        requestGeneration++;
        super.onFragmentDestroy();
    }

    private void refresh() {
        stopBadgeListeners();
        badgeViews.clear();
        int generation = ++requestGeneration;
        Map<Long, String> selected = sources(currentAccount);
        content.removeAllViews();
        if (selected.isEmpty()) {
            showStatus(R.string.WeloGramFeedEmpty);
            return;
        }

        showStatus(R.string.WeloGramFeedLoading);
        Batch batch = new Batch(generation, selected.size());
        for (Map.Entry<Long, String> source : selected.entrySet()) {
            long channelId = source.getKey();
            TLRPC.Chat cached = getMessagesController().getChat(channelId);
            if (cached != null && !cached.min && cached.broadcast && cached.access_hash != 0) {
                loadHistory(batch, cached);
            } else {
                getMessagesController().getUserNameResolver().resolve(source.getValue(), null, true, peerId -> {
                    if (!isCurrent(batch)) {
                        return;
                    }
                    if (peerId != null && peerId == -channelId) {
                        TLRPC.Chat channel = getMessagesController().getChat(channelId);
                        if (channel != null && channel.broadcast && !channel.min && channel.access_hash != 0) {
                            loadHistory(batch, channel);
                            return;
                        }
                    }
                    batch.failed++;
                    finishSource(batch);
                });
            }
        }
    }

    private void loadHistory(Batch batch, TLRPC.Chat channel) {
        TLRPC.TL_messages_getHistory request = new TLRPC.TL_messages_getHistory();
        request.peer = getMessagesController().getInputPeer(-channel.id);
        request.limit = POSTS_PER_CHANNEL;
        int requestId = getConnectionsManager().sendRequest(request, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (!isCurrent(batch)) {
                return;
            }
            if (response instanceof TLRPC.messages_Messages) {
                for (TLRPC.Message message : ((TLRPC.messages_Messages) response).messages) {
                    if (message instanceof TLRPC.TL_message && message.id > 0 && message.date > 0) {
                        batch.posts.add(new Post(channel.id, channel.title, message));
                    }
                }
            } else {
                batch.failed++;
            }
            finishSource(batch);
        }));
        getConnectionsManager().bindRequestToGuid(requestId, classGuid);
    }

    private boolean isCurrent(Batch batch) {
        return !isFinished && batch.generation == requestGeneration;
    }

    private void finishSource(Batch batch) {
        if (--batch.remaining != 0 || !isCurrent(batch)) {
            return;
        }
        content.removeAllViews();
        if (batch.posts.isEmpty()) {
            showStatus(batch.failed > 0 ? R.string.WeloGramFeedUnavailable : R.string.WeloGramFeedNoPosts);
            return;
        }
        batch.posts.sort(Comparator.comparingInt((Post post) -> post.message.date).reversed());
        if (batch.failed > 0) {
            showStatus(R.string.WeloGramFeedPartial);
        }
        for (Post post : batch.posts) {
            addPost(post);
        }
        startBadgeListeners();
    }

    private void startBadgeListeners() {
        if (!observingBadges || !badgeListeners.isEmpty()) {
            return;
        }
        for (Map.Entry<Long, List<ImageView>> entry : badgeViews.entrySet()) {
            badgeListeners.add(WeloGramBadges.observe("channel", entry.getKey(), badge -> {
                for (ImageView icon : entry.getValue()) {
                    icon.setVisibility(badge == null ? View.GONE : View.VISIBLE);
                }
            }));
        }
    }

    private void stopBadgeListeners() {
        for (ListenerRegistration listener : badgeListeners) {
            listener.remove();
        }
        badgeListeners.clear();
    }

    private void showStatus(int label) {
        TextView status = createText(context.getString(label), 15, Theme.key_windowBackgroundWhiteGrayText);
        status.setPadding(dp(6), dp(16), dp(6), dp(16));
        content.addView(status);
    }

    private void addPost(Post post) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(13), dp(16), dp(13));
        card.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(18),
                getThemedColor(Theme.key_windowBackgroundWhite), getThemedColor(Theme.key_listSelector)));
        TextView title = createText(post.title, 16, Theme.key_windowBackgroundWhiteBlackText);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        LinearLayout authorRow = new LinearLayout(context);
        authorRow.setOrientation(LinearLayout.HORIZONTAL);
        authorRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        authorRow.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        ImageView badgeIcon = new ImageView(context);
        badgeIcon.setImageResource(R.drawable.welogram_verified);
        badgeIcon.setColorFilter(getThemedColor(Theme.key_windowBackgroundWhiteBlueText4));
        badgeIcon.setContentDescription(context.getString(R.string.WeloGramVerified));
        badgeIcon.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(dp(17), dp(17));
        badgeParams.setMarginStart(dp(6));
        authorRow.addView(badgeIcon, badgeParams);
        badgeViews.computeIfAbsent(post.channelId, ignored -> new ArrayList<>()).add(badgeIcon);
        card.addView(authorRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        String date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                .format(new Date(post.message.date * 1000L));
        card.addView(createText(date, 12, Theme.key_windowBackgroundWhiteGrayText));

        TextView message = createText(TextUtils.isEmpty(post.message.message)
                ? context.getString(R.string.WeloGramFeedMedia) : post.message.message, 15, Theme.key_windowBackgroundWhiteBlackText);
        message.setPadding(0, dp(9), 0, dp(6));
        message.setMaxLines(8);
        message.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(message);
        card.addView(createText(context.getString(R.string.WeloGramFeedOriginal), 14, Theme.key_windowBackgroundWhiteBlueText4));
        card.setOnClickListener(view -> {
            Bundle args = new Bundle();
            args.putLong("chat_id", post.channelId);
            args.putInt("message_id", post.message.id);
            if (getMessagesController().checkCanOpenChat(args, this)) {
                presentFragment(new ChatActivity(args));
            }
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(10);
        content.addView(card, params);
    }

    private TextView createText(String text, int size, int color) {
        TextView label = new TextView(context);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(getThemedColor(color));
        return label;
    }

    private static final class Batch {
        final int generation;
        final ArrayList<Post> posts = new ArrayList<>();
        int remaining;
        int failed;

        Batch(int generation, int remaining) {
            this.generation = generation;
            this.remaining = remaining;
        }
    }

    private static final class Post {
        final long channelId;
        final String title;
        final TLRPC.Message message;

        Post(long channelId, String title, TLRPC.Message message) {
            this.channelId = channelId;
            this.title = title;
            this.message = message;
        }
    }
}
