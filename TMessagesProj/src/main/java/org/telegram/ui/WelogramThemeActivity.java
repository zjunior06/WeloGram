package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;

public final class WelogramThemeActivity extends BaseFragment {
    private static final String LAVANDA = "Lavanda";
    private static final String NOITE = "Noite Violeta";

    @Override
    public View createView(Context context) {
        actionBar.setTitle(context.getString(R.string.WeloGramThemeTitle));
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
        content.setPadding(dp(16), dp(10), dp(16), dp(24));
        scroll.addView(content);

        boolean followSystem = Theme.selectedAutoNightType == Theme.AUTO_NIGHT_TYPE_SYSTEM
                && Theme.getCurrentNightTheme() == Theme.getTheme(NOITE)
                && Theme.getCurrentTheme() == Theme.getTheme(LAVANDA);
        addPreview(context, content, LAVANDA, 0xFFF2E9FA, 0xFFFFFAFF, 0xFFE5D3FC, 0xFF2E1B3D, followSystem);
        addPreview(context, content, NOITE, 0xFF181221, 0xFF2C2239, 0xFF513275, 0xFFF4EAFE, followSystem);

        TextCell system = new TextCell(context, 16, false, false, getResourceProvider());
        system.setTextAndValue(context.getString(R.string.WeloGramThemeFollowSystem),
                followSystem ? context.getString(R.string.WeloGramThemeActive) : "", false, false);
        int background = getThemedColor(Theme.key_windowBackgroundWhite);
        system.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(16), background, getThemedColor(Theme.key_listSelector)));
        system.setOnClickListener(v -> applyTheme(context, LAVANDA, true));
        content.addView(system, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));

        fragmentView = scroll;
        return fragmentView;
    }

    private void addPreview(Context context, LinearLayout parent, String name, int background, int incoming, int outgoing,
                            int textColor, boolean followSystem) {
        LinearLayout preview = new LinearLayout(context);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setPadding(dp(16), dp(14), dp(16), dp(14));
        preview.setBackground(Theme.createRoundRectDrawable(dp(18), background));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(12);
        parent.addView(preview, params);

        TextView title = new TextView(context);
        title.setTextColor(textColor);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextSize(17);
        title.setText(!followSystem && Theme.getTheme(name) == Theme.getActiveTheme()
                ? context.getString(R.string.WeloGramThemeSelected, name) : name);
        preview.addView(title);
        addBubble(context, preview, R.string.WeloGramThemeSampleIncoming, incoming, textColor, Gravity.START);
        addBubble(context, preview, R.string.WeloGramThemeSampleOutgoing, outgoing, textColor, Gravity.END);
        preview.setOnClickListener(v -> applyTheme(context, name, false));
        preview.setFocusable(true);
        preview.setContentDescription(context.getString(R.string.WeloGramThemeApply, title.getText()));
    }

    private void addBubble(Context context, LinearLayout parent, int message, int background, int textColor, int gravity) {
        TextView bubble = new TextView(context);
        bubble.setText(message);
        bubble.setTextColor(textColor);
        bubble.setTextSize(14);
        bubble.setPadding(dp(11), dp(7), dp(11), dp(7));
        bubble.setBackground(Theme.createRoundRectDrawable(dp(12), background));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.gravity = gravity;
        params.topMargin = dp(7);
        parent.addView(bubble, params);
    }

    private void applyTheme(Context context, String name, boolean followSystem) {
        Theme.ThemeInfo selected = Theme.getTheme(name);
        Theme.ThemeInfo dark = Theme.getTheme(NOITE);
        if (selected == null || dark == null) {
            return;
        }

        Theme.selectedAutoNightType = followSystem ? Theme.AUTO_NIGHT_TYPE_SYSTEM : Theme.AUTO_NIGHT_TYPE_NONE;
        Theme.cancelAutoNightThemeCallbacks();
        Theme.applyTheme(selected, false);
        if (followSystem) {
            Theme.setCurrentNightTheme(dark);
            int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            if (night == Configuration.UI_MODE_NIGHT_YES) {
                Theme.applyTheme(dark, true);
            }
        }
        Theme.saveAutoNightThemeConfig();
        if (getParentLayout() != null) {
            getParentLayout().rebuildAllFragmentViews(true, true);
        }
    }
}
