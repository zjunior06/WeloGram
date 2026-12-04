package org.telegram.messenger;

import com.google.firebase.Timestamp;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.ListenerRegistration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class WeloGramBadges {
    private WeloGramBadges() {
    }

    public interface Listener {
        void onBadgeChanged(Badge badge);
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
            listener.onBadgeChanged(snapshot != null && snapshot.exists() ? readBadge(snapshot) : null);
        });
    }

    private static Badge readBadge(DocumentSnapshot snapshot) {
        Object description = snapshot.get("description");
        if (!(description instanceof String) || ((String) description).isEmpty()) {
            return null;
        }
        Object verifiedAt = snapshot.get("verifiedAt");
        Object storedProfiles = snapshot.get("related");
        List<RelatedProfile> profiles = new ArrayList<>();
        if (storedProfiles instanceof List<?>) {
            for (Object entry : (List<?>) storedProfiles) {
                if (profiles.size() == 3) {
                    break;
                }
                if (entry instanceof Map<?, ?>) {
                    Map<?, ?> profile = (Map<?, ?>) entry;
                    Object username = profile.get("username");
                    Object peerId = profile.get("peerId");
                    if (username instanceof String && isPublicUsername((String) username)
                            && peerId instanceof Long && (long) peerId != 0 && (long) peerId != Long.MIN_VALUE) {
                        profiles.add(new RelatedProfile((String) username, (long) peerId));
                    }
                }
            }
        }
        return new Badge((String) description, verifiedAt instanceof Timestamp ? (Timestamp) verifiedAt : null, profiles);
    }

    public static boolean isPublicUsername(String value) {
        return value.matches("[a-zA-Z][a-zA-Z0-9_]{0,31}");
    }

    public static final class Badge {
        public final String description;
        public final Timestamp verifiedAt;
        public final List<RelatedProfile> related;

        private Badge(String description, Timestamp verifiedAt, List<RelatedProfile> related) {
            this.description = description;
            this.verifiedAt = verifiedAt;
            this.related = Collections.unmodifiableList(related);
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Badge)) {
                return false;
            }
            Badge badge = (Badge) other;
            return description.equals(badge.description) && Objects.equals(verifiedAt, badge.verifiedAt) && related.equals(badge.related);
        }

        @Override
        public int hashCode() {
            return Objects.hash(description, verifiedAt, related);
        }
    }

    public static final class RelatedProfile {
        public final String username;
        public final long peerId;

        private RelatedProfile(String username, long peerId) {
            this.username = username;
            this.peerId = peerId;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof RelatedProfile)) {
                return false;
            }
            RelatedProfile profile = (RelatedProfile) other;
            return peerId == profile.peerId && username.equals(profile.username);
        }

        @Override
        public int hashCode() {
            return Objects.hash(username, peerId);
        }
    }
}
