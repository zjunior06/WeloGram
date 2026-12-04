package org.telegram.ui.Components;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.ui.ActionBar.Theme;

/** Colors used only on Welogram's welcome and sign-in screens. */
public final class WelogramAuthColors {
    private static final Theme.ResourcesProvider PROVIDER = WelogramAuthColors::getColor;

    private WelogramAuthColors() {
    }

    public static Theme.ResourcesProvider resourcesProvider() {
        return PROVIDER;
    }

    public static int getColor(int key) {
        if (!"com.welogram.app".equals(ApplicationLoader.applicationContext.getPackageName())) {
            return Theme.getColor(key);
        }

        boolean dark = Theme.isCurrentThemeDark();
        if (key == Theme.key_windowBackgroundWhite) {
            return dark ? 0xFF191425 : 0xFFF8F3FF;
        }
        if (key == Theme.key_featuredStickers_addButton || key == Theme.key_chats_actionBackground) {
            return 0xFF8057CF;
        }
        if (key == Theme.key_featuredStickers_addButton2 || key == Theme.key_featuredStickers_addButtonPressed) {
            return 0xFF7047BB;
        }
        if (key == Theme.key_featuredStickers_buttonText || key == Theme.key_chats_actionIcon) {
            return 0xFFFFFFFF;
        }
        if (key == Theme.key_windowBackgroundWhiteBlueText4 || key == Theme.key_windowBackgroundWhiteBlueText2
                || key == Theme.key_windowBackgroundWhiteInputFieldActivated || key == Theme.key_windowBackgroundWhiteValueText
                || key == Theme.key_chat_messageLinkIn || key == Theme.key_login_progressOuter) {
            return dark ? 0xFFC2A9FF : 0xFF7044B9;
        }
        return Theme.getColor(key);
    }
}
