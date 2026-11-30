package org.telegram.ui.Stars;

import android.content.Context;
import android.graphics.Canvas;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Second step of the Send Stars flow: pick a Stars amount (from server gift
 * options) for the chosen recipient and send it. Shows a random celebratory
 * emoji while confirming, matching the reference flow.
 */
public class SendStarsAmountActivity extends BaseFragment {

    private static final String[] SURPRISE_EMOJI = { "🍉", "🍓", "🍒", "🍍", "⭐", "🎉", "💎", "🌟" };

    private final TLRPC.User user;
    private final ListAdapter adapter = new ListAdapter();
    private final ArrayList<TL_stars.TL_starsGiftOption> options = new ArrayList<>();
    private BagRandomizer<String> emojiRandomizer;
    private TextView surpriseEmojiView;
    private boolean sending;

    public SendStarsAmountActivity(TLRPC.User user) {
        this.user = user;
    }

    @Override
    public boolean onFragmentCreate() {
        emojiRandomizer = new BagRandomizer<>(Arrays.asList(SURPRISE_EMOJI));
        return super.onFragmentCreate();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(LocaleController.getString(R.string.TelegramStarsSendTitle));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        FrameLayout frame = new FrameLayout(context);
        fragmentView = frame;

        surpriseEmojiView = new TextView(context);
        surpriseEmojiView.setTextSize(64);
        surpriseEmojiView.setGravity(Gravity.CENTER);
        surpriseEmojiView.setText(emojiRandomizer.next());
        frame.addView(surpriseEmojiView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, AndroidUtilities.dp(120), Gravity.TOP | Gravity.CENTER_HORIZONTAL, 0, 24, 0, 0));

        RecyclerView listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context));
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((view, position) -> {
            if (position < 0 || position >= options.size() || sending) {
                return;
            }
            sendStars(options.get(position));
        });
        frame.addView(listView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.TOP, 0, 150, 0, 0));

        loadOptions();
        return fragmentView;
    }

    private void loadOptions() {
        options.clear();
        ArrayList<TL_stars.TL_starsGiftOption> giftOptions = StarsController.getInstance(currentAccount).getGiftOptions();
        if (giftOptions != null) {
            options.addAll(giftOptions);
        }
        adapter.notifyDataSetChanged();
    }

    private void sendStars(TL_stars.TL_starsGiftOption option) {
        if (sending) {
            return;
        }
        sending = true;
        surpriseEmojiView.setText(emojiRandomizer.next());
        StarsController.getInstance(currentAccount).sendStarsToUser(option, user.id, (success, error) -> {
            sending = false;
            if (success) {
                BulletinFactory.of(this)
                        .createSimpleBulletin(R.raw.stars_send, getString(R.string.StarsGiftSentPopup))
                        .show();
                finishFragment();
            } else {
                if (getContext() != null) {
                    BulletinFactory.of(this).showForError(error);
                }
            }
        });
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return options.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            TextView textView = new TextView(parent.getContext());
            textView.setTextSize(18);
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
            textView.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            textView.setPadding(AndroidUtilities.dp(24), 0, AndroidUtilities.dp(24), 0);
            textView.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(64)));
            return new RecyclerListView.Holder(textView);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            TextView textView = (TextView) holder.itemView;
            TL_stars.TL_starsGiftOption option = options.get(position);
            textView.setText(option.stars + " ★");
        }
    }

    @Override
    public String getFragmentTag() {
        return "sendStarsAmount";
    }
}
