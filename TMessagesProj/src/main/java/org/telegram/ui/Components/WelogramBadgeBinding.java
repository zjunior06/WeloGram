package org.telegram.ui.Components;

import com.google.firebase.firestore.ListenerRegistration;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.WeloGramBadges;
import org.telegram.tgnet.TLRPC;

public final class WelogramBadgeBinding {
    private final VisibilityListener listener;
    private ListenerRegistration registration;
    private String type;
    private long id;
    private long generation;
    private boolean visible;

    public interface VisibilityListener {
        void setVisible(boolean visible);
    }

    public WelogramBadgeBinding(VisibilityListener listener) {
        this.listener = listener;
    }

    public void bind(long userId, TLRPC.Chat chat) {
        if (userId == 0 && chat == null || !WeloGramBadges.isEnabled()) {
            clear();
            return;
        }
        String nextType = userId != 0 ? "user" : ChatObject.isChannel(chat) ? "channel" : "chat";
        long nextId = userId != 0 ? userId : chat.id;
        if (nextId == id && nextType.equals(type)) return;
        clear();
        id = nextId;
        type = nextType;
        long boundGeneration = generation;
        registration = WeloGramBadges.observe(type, id, badge -> {
            if (generation == boundGeneration) setVisible(badge != null);
        });
    }

    public void clear() {
        generation++;
        if (registration != null) {
            registration.remove();
            registration = null;
        }
        id = 0;
        type = null;
        setVisible(false);
    }

    private void setVisible(boolean value) {
        if (visible != value) {
            visible = value;
            listener.setVisible(value);
        }
    }
}
