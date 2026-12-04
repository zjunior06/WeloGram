package org.telegram.messenger;

import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

public final class WeloGramBadges {
    private WeloGramBadges() {
    }

    public interface Listener {
        void onBadgeChanged(String description);
    }

    public static boolean isEnabled() {
        return "com.welogram.app".equals(ApplicationLoader.applicationContext.getPackageName());
    }

    public static DocumentReference badge(String type, long id) {
        return FirebaseFirestore.getInstance().collection("welogram_badges").document(type + ":" + id);
    }

    public static DocumentReference admin(String uid) {
        return FirebaseFirestore.getInstance().collection("welogram_badge_admins").document(uid);
    }

    public static ListenerRegistration observe(String type, long id, Listener listener) {
        return badge(type, id).addSnapshotListener((snapshot, error) -> {
            if (error != null) {
                listener.onBadgeChanged(null);
                return;
            }
            listener.onBadgeChanged(snapshot != null && snapshot.exists() ? snapshot.getString("description") : null);
        });
    }
}
