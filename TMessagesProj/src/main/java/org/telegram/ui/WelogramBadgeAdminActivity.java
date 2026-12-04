package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.google.android.gms.tasks.Task;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.Source;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.messenger.WeloGramBadges;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCell;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class WelogramBadgeAdminActivity extends BaseFragment {
    private final FirebaseAuth auth = FirebaseAuth.getInstance();
    private TextView status;
    private TextCell signIn;
    private TextCell signOut;
    private TextCell grant;
    private TextCell revoke;
    private boolean admin;
    private boolean working;
    private int permissionCheck;

    public WelogramBadgeAdminActivity(int account) {
        currentAccount = account;
    }

    @Override
    public View createView(Context context) {
        actionBar.setTitle(welogramString(R.string.WeloGramHubBadges));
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
        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setBackgroundColor(getThemedColor(Theme.key_windowBackgroundWhite));
        scroll.addView(content);

        status = new TextView(context);
        status.setTextSize(14);
        status.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteGrayText));
        status.setPadding(dp(20), dp(18), dp(20), dp(12));
        content.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        signIn = addAction(content, R.string.WeloGramAdminSignIn, this::showSignIn);
        grant = addAction(content, R.string.WeloGramGrantBadge, () -> choosePeerType(false));
        revoke = addAction(content, R.string.WeloGramRevokeBadge, () -> choosePeerType(true));
        signOut = addAction(content, R.string.WeloGramAdminSignOut, () -> {
            permissionCheck++;
            auth.signOut();
            admin = false;
            updateActions(R.string.WeloGramAdminSignInInfo);
        });
        updateActions(R.string.WeloGramAdminSignInInfo);
        fragmentView = scroll;
        return fragmentView;
    }

    @Override
    public void onResume() {
        super.onResume();
        checkPermission();
    }

    private TextCell addAction(LinearLayout parent, int label, Runnable action) {
        TextCell cell = new TextCell(parent.getContext(), 20, false, false, getResourceProvider());
        cell.setText(welogramString(label), false);
        cell.setBackground(Theme.createSelectorDrawable(getThemedColor(Theme.key_listSelector), 2));
        cell.setOnClickListener(v -> action.run());
        parent.addView(cell, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)));
        return cell;
    }

    private void updateActions(int statusText) {
        if (status == null || isFinished) {
            return;
        }
        status.setText(welogramString(statusText));
        boolean signedIn = auth.getCurrentUser() != null;
        signIn.setVisibility(signedIn ? View.GONE : View.VISIBLE);
        signOut.setVisibility(signedIn ? View.VISIBLE : View.GONE);
        grant.setVisibility(admin ? View.VISIBLE : View.GONE);
        revoke.setVisibility(admin ? View.VISIBLE : View.GONE);
        signIn.setEnabled(!working);
        signOut.setEnabled(!working);
        grant.setEnabled(!working);
        revoke.setEnabled(!working);
    }

    private void checkPermission() {
        int check = ++permissionCheck;
        FirebaseUser user = auth.getCurrentUser();
        admin = false;
        if (user == null) {
            updateActions(R.string.WeloGramAdminSignInInfo);
            return;
        }
        updateActions(R.string.WeloGramAdminChecking);
        WeloGramBadges.admin(user.getUid()).get(Source.SERVER).addOnCompleteListener(task -> {
            if (isFinished || check != permissionCheck) {
                return;
            }
            if (!task.isSuccessful()) {
                updateActions(R.string.WeloGramAdminCheckFailed);
                return;
            }
            admin = Boolean.TRUE.equals(task.getResult().getBoolean("enabled"));
            updateActions(admin ? R.string.WeloGramAdminReady : R.string.WeloGramAdminDenied);
        });
    }

    private void showSignIn() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        LinearLayout form = newForm(context);
        EditText email = addField(form, R.string.WeloGramAdminEmail, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = addField(form, R.string.WeloGramAdminPassword, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        showDialog(new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(welogramString(R.string.WeloGramAdminSignIn))
                .setView(form)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.OK), (dialog, button) -> {
                    String emailAddress = email.getText().toString().trim();
                    String secret = password.getText().toString();
                    if (emailAddress.isEmpty() || secret.isEmpty()) {
                        showMessage(R.string.WeloGramAdminMissingCredentials);
                        return;
                    }
                    working = true;
                    updateActions(R.string.WeloGramAdminChecking);
                    auth.signInWithEmailAndPassword(emailAddress, secret).addOnCompleteListener(task -> {
                        working = false;
                        if (task.isSuccessful()) {
                            checkPermission();
                        } else {
                            updateActions(R.string.WeloGramAdminSignInFailed);
                        }
                    });
                }).create());
    }

    private void choosePeerType(boolean remove) {
        if (!admin || working || getParentActivity() == null) {
            return;
        }
        String[] labels = {welogramString(R.string.WeloGramPeerUser), welogramString(R.string.WeloGramPeerGroup), welogramString(R.string.WeloGramPeerChannel)};
        String[] types = {"user", "chat", "channel"};
        showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(welogramString(remove ? R.string.WeloGramRevokeBadge : R.string.WeloGramGrantBadge))
                .setItems(labels, (dialog, index) -> showBadgeForm(types[index], remove))
                .setNegativeButton(getString(R.string.Cancel), null)
                .create());
    }

    private void showBadgeForm(String type, boolean remove) {
        Context context = getParentActivity();
        if (context == null || !admin || working) {
            return;
        }
        LinearLayout form = newForm(context);
        EditText peerId = addField(form, R.string.WeloGramPeerId, InputType.TYPE_CLASS_NUMBER);
        EditText description = remove ? null : addField(form, R.string.WeloGramBadgeDescription, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        EditText related = remove ? null : addField(form, R.string.WeloGramBadgeRelatedHint, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        showDialog(new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(welogramString(remove ? R.string.WeloGramRevokeBadge : R.string.WeloGramGrantBadge))
                .setView(form)
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.OK), (dialog, button) -> saveBadge(type, peerId.getText().toString(), description == null ? null : description.getText().toString().trim(), related == null ? "" : related.getText().toString()))
                .create());
    }

    private LinearLayout newForm(Context context) {
        LinearLayout form = new LinearLayout(context);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(4), dp(24), dp(4));
        return form;
    }

    private EditText addField(LinearLayout form, int hint, int inputType) {
        EditText field = new EditText(form.getContext());
        field.setSingleLine(true);
        field.setInputType(inputType);
        field.setHint(welogramString(hint));
        field.setTextColor(getThemedColor(Theme.key_windowBackgroundWhiteBlackText));
        field.setHintTextColor(getThemedColor(Theme.key_windowBackgroundWhiteHintText));
        form.addView(field, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return field;
    }

    private void saveBadge(String type, String enteredId, String description, String relatedInput) {
        if (!admin || working) {
            return;
        }
        long id;
        try {
            id = Long.parseLong(enteredId.trim());
            if (id <= 0) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException exception) {
            showMessage(R.string.WeloGramBadgeInvalidId);
            return;
        }
        if (description != null && (description.isEmpty() || description.length() > 240)) {
            showMessage(R.string.WeloGramBadgeInvalidDescription);
            return;
        }
        LinkedHashSet<String> usernames = new LinkedHashSet<>();
        if (!relatedInput.trim().isEmpty()) {
            for (String entry : relatedInput.split(",", -1)) {
                String username = entry.trim().replaceFirst("^@", "");
                if (!WeloGramBadges.isPublicUsername(username)) {
                    showMessage(R.string.WeloGramBadgeRelatedInvalid);
                    return;
                }
                usernames.add(username.toLowerCase(Locale.ROOT));
            }
            if (usernames.size() > 3) {
                showMessage(R.string.WeloGramBadgeRelatedInvalid);
                return;
            }
        }

        working = true;
        updateActions(R.string.WeloGramAdminSaving);
        DocumentReference badge = WeloGramBadges.badge(type, id);
        if (description == null) {
            finishBadgeWrite(badge.delete(), true);
        } else {
            resolveRelatedProfiles(badge, description, new ArrayList<>(usernames), new ArrayList<>());
        }
    }

    private void resolveRelatedProfiles(DocumentReference badge, String description, List<String> usernames, List<Map<String, Object>> profiles) {
        if (isFinished) {
            return;
        }
        if (profiles.size() == usernames.size()) {
            Map<String, Object> data = new HashMap<>();
            data.put("description", description);
            data.put("verifiedAt", FieldValue.serverTimestamp());
            data.put("related", profiles);
            finishBadgeWrite(badge.set(data), false);
            return;
        }
        String username = usernames.get(profiles.size());
        getMessagesController().getUserNameResolver().resolve(username, null, true, peerId -> {
            if (isFinished) {
                return;
            }
            if (peerId == null || peerId == 0) {
                working = false;
                updateActions(R.string.WeloGramAdminReady);
                showMessage(R.string.WeloGramBadgeRelatedUnavailable);
                return;
            }
            Map<String, Object> profile = new HashMap<>();
            profile.put("username", username);
            profile.put("peerId", peerId);
            profiles.add(profile);
            resolveRelatedProfiles(badge, description, usernames, profiles);
        });
    }

    private void finishBadgeWrite(Task<Void> operation, boolean remove) {
        operation.addOnCompleteListener(task -> {
            working = false;
            if (task.isSuccessful()) {
                updateActions(remove ? R.string.WeloGramBadgeRevoked : R.string.WeloGramBadgeGranted);
            } else {
                checkPermission();
                showMessage(R.string.WeloGramAdminSaveFailed);
            }
        });
    }

    private static String welogramString(int id) {
        return ApplicationLoader.applicationContext.getString(id);
    }

    private void showMessage(int text) {
        if (!isFinished && getParentActivity() != null) {
            showDialog(new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                    .setMessage(welogramString(text))
                    .setPositiveButton(getString(R.string.OK), null)
                    .create());
        }
    }
}
