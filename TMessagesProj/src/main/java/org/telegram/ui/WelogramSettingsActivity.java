package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.AppIconsSelectorCell;
import org.telegram.ui.Cells.TextCell;

public class WelogramSettingsActivity extends BaseFragment {
    private final WelogramUpdater updater = new WelogramUpdater(this);

    public WelogramSettingsActivity(int account) {
        currentAccount = account;
    }

    @Override
    public View createView(Context context) {
        actionBar.setTitle(context.getString(R.string.WeloGramSettingsTitle));
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        ScrollView scroll = new ScrollView(context);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundGray));
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(24));
        scroll.addView(content);

        addBrandCard(context, content);

        addSection(context, content, R.string.WeloGramHubBadges);
        LinearLayout badgeCard = addCard(context, content);
        addAction(context, badgeCard, R.string.WeloGramHubManageBadges, R.drawable.welogram_verified, false,
                () -> presentFragment(new WelogramBadgeAdminActivity(currentAccount)));

        addSection(context, content, R.string.WeloGramHubAppearance);
        LinearLayout appearanceCard = addCard(context, content);
        addAction(context, appearanceCard, R.string.WeloGramThemeTitle, R.drawable.settings_chat, true,
                () -> presentFragment(new WelogramThemeActivity()));
        TextView iconHeading = text(context, context.getString(R.string.WeloGramHubLauncherIcon), 16, true);
        iconHeading.setPadding(dp(18), dp(14), dp(18), 0);
        appearanceCard.addView(iconHeading);
        appearanceCard.addView(new AppIconsSelectorCell(context, this, currentAccount),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(116)));

        addSection(context, content, R.string.WeloGramHubProject);
        LinearLayout projectCard = addCard(context, content);
        addAction(context, projectCard, R.string.WeloGramUpdateCheck, R.drawable.msg_download, true, updater::check);
        addAction(context, projectCard, R.string.WeloGramHubReleases, R.drawable.msg_download, true,
                () -> Browser.openUrl(context, "https://github.com/zjunior06/WeloGram/releases/tag/welogram-latest"));
        addAction(context, projectCard, R.string.WeloGramHubSource, R.drawable.msg_link, false,
                () -> Browser.openUrl(context, "https://github.com/zjunior06/WeloGram"));

        fragmentView = scroll;
        return fragmentView;
    }

    private void addBrandCard(Context context, LinearLayout parent) {
        LinearLayout hero = new LinearLayout(context);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        hero.setPadding(dp(15), dp(12), dp(20), dp(12));
        hero.setBackground(Theme.createRoundRectDrawable(dp(22), Theme.isCurrentThemeDark() ? 0xFF2B2040 : 0xFFF0E6FF));
        parent.addView(hero, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageView icon = new ImageView(context);
        icon.setImageResource(R.drawable.welogram_entry_art);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        hero.addView(icon, new LinearLayout.LayoutParams(dp(76), dp(76)));

        LinearLayout titles = new LinearLayout(context);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(12), 0, 0, 0);
        hero.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView title = text(context, context.getString(R.string.WeloGramName), 24, true);
        titles.addView(title);
        try {
            String version = context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
            if (version != null && !version.isEmpty()) {
                TextView versionView = text(context, context.getString(R.string.WeloGramHubVersion, version), 13, false);
                versionView.setTextColor(Theme.isCurrentThemeDark() ? 0xFFD7C1FD : 0xFF63459B);
                titles.addView(versionView);
            }
        } catch (PackageManager.NameNotFoundException ignored) {
            // The hub can still be used if package version information is unavailable.
        }
    }

    private void addSection(Context context, LinearLayout parent, int label) {
        TextView header = text(context, context.getString(label), 14, true);
        header.setTextColor(Theme.isCurrentThemeDark() ? 0xFFC2A9FF : 0xFF7044B9);
        header.setPaddingRelative(dp(6), dp(21), dp(6), dp(8));
        parent.addView(header);
    }

    private LinearLayout addCard(Context context, LinearLayout parent) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Theme.createRoundRectDrawable(dp(16), getThemedColor(Theme.key_windowBackgroundWhite)));
        parent.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return card;
    }

    private void addAction(Context context, LinearLayout card, int label, int icon, boolean divider, Runnable action) {
        TextCell cell = new TextCell(context, 18, false, false, getResourceProvider());
        cell.setTextAndIcon(context.getString(label), icon, divider);
        cell.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(16), 0, getThemedColor(Theme.key_listSelector)));
        cell.setOnClickListener(v -> action.run());
        card.addView(cell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(53)));
    }

    private TextView text(Context context, String value, int size, boolean bold) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        if (bold) {
            text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return text;
    }
}
