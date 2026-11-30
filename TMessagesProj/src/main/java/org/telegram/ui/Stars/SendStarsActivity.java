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
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.UserCell;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.EmptyTextProgressView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Full-screen "Send Stars" flow: pick a recipient via search, pick an amount,
 * then send Stars. Mirrors the Telegram-style picker shown in the reference video.
 */
public class SendStarsActivity extends BaseFragment {

    private final ArrayList<TLRPC.Dialog> dialogs = new ArrayList<>();
    private final ArrayList<TLRPC.Dialog> searchResult = new ArrayList<>();

    private RecyclerListView listView;
    private ListAdapter adapter;
    private EmptyTextProgressView emptyView;
    private EditTextBoldCursor searchEditText;
    private View searchBackground;
    private boolean searching;

    public SendStarsActivity() {
    }

    @Override
    public boolean onFragmentCreate() {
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

        fragmentView = new FrameLayout(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, heightMeasureSpec);
                int w = getMeasuredWidth();
                int searchH = AndroidUtilities.dp(56);
                searchBackground.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(searchH, MeasureSpec.EXACTLY));
                searchEditText.measure(MeasureSpec.makeMeasureSpec(w - AndroidUtilities.dp(32), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(searchH, MeasureSpec.EXACTLY));
                listView.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight() - searchH, MeasureSpec.EXACTLY));
                emptyView.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(getMeasuredHeight() - searchH, MeasureSpec.EXACTLY));
            }

            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                int w = right - left;
                int searchH = AndroidUtilities.dp(56);
                searchBackground.layout(0, 0, w, searchH);
                searchEditText.layout(AndroidUtilities.dp(16), 0, w - AndroidUtilities.dp(16), searchH);
                listView.layout(0, searchH, w, bottom - top);
                emptyView.layout(0, searchH, w, bottom - top);
            }

            @Override
            protected boolean drawChild(Canvas canvas, View child, long drawingTime) {
                boolean r = super.drawChild(canvas, child, drawingTime);
                if (child == listView || child == emptyView) {
                    parentLayout.drawHeaderShadow(canvas, AndroidUtilities.dp(56));
                }
                return r;
            }
        };
        FrameLayout frame = (FrameLayout) fragmentView;

        searchBackground = new View(context);
        searchBackground.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        frame.addView(searchBackground);

        searchEditText = new EditTextBoldCursor(context);
        searchEditText.setTextSize(16);
        searchEditText.setHint(LocaleController.getString(R.string.TelegramStarsSearchPeople));
        searchEditText.setSingleLine(true);
        searchEditText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_FILTER);
        searchEditText.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchEditText.setBackgroundDrawable(null);
        searchEditText.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        searchEditText.setCursorSize(AndroidUtilities.dp(20));
        searchEditText.setCursorWidth(1.5f);
        searchEditText.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        searchEditText.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText));
        frame.addView(searchEditText);
        searchEditText.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchDialogs(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context));
        listView.setVerticalScrollBarEnabled(false);
        listView.setAdapter(adapter = new ListAdapter(context));
        DefaultItemAnimator animator = new DefaultItemAnimator();
        animator.setDelayAnimations(false);
        listView.setItemAnimator(animator);
        listView.setOnItemClickListener((view, position) -> {
            TLRPC.Dialog dialog = searching ? searchResult.get(position) : dialogs.get(position);
            long did = dialog.id;
            TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(did);
            if (user == null) {
                return;
            }
            presentFragment(new SendStarsAmountActivity(user));
        });
        frame.addView(listView);

        emptyView = new EmptyTextProgressView(context);
        emptyView.setText(LocaleController.getString(R.string.NoContacts));
        emptyView.showTextView();
        frame.addView(emptyView);

        loadDialogs();
        return fragmentView;
    }

    private void loadDialogs() {
        dialogs.clear();
        ArrayList<TLRPC.Dialog> all = MessagesController.getInstance(currentAccount).dialogs;
        if (all != null) {
            for (TLRPC.Dialog d : all) {
                if (d.id > 0) {
                    dialogs.add(d);
                }
            }
        }
        updateList();
    }

    private void searchDialogs(String query) {
        if (TextUtils.isEmpty(query)) {
            searching = false;
            searchResult.clear();
            updateList();
            return;
        }
        searching = true;
        searchResult.clear();
        String q = query.toLowerCase();
        for (TLRPC.Dialog d : dialogs) {
            TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(d.id);
            String name = user == null ? "" : UserObject.getUserName(user).toLowerCase();
            String username = user == null || user.username == null ? "" : user.username.toLowerCase();
            if (name.contains(q) || username.contains(q)) {
                searchResult.add(d);
            }
        }
        updateList();
    }

    private void updateList() {
        int count = searching ? searchResult.size() : dialogs.size();
        adapter.notifyDataSetChanged();
        emptyView.setVisibility(count == 0 ? View.VISIBLE : View.GONE);
        listView.setVisibility(count == 0 ? View.GONE : View.VISIBLE);
    }

    private class ListAdapter extends RecyclerListView.SelectionAdapter {

        private final Context ctx;

        ListAdapter(Context context) {
            this.ctx = context;
        }

        @Override
        public boolean isEnabled(RecyclerView.ViewHolder holder) {
            return true;
        }

        @Override
        public int getItemCount() {
            return searching ? searchResult.size() : dialogs.size();
        }

        @NonNull
        @Override
        public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            UserCell cell = new UserCell(ctx, 0, 0, false);
            cell.setLayoutParams(new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, AndroidUtilities.dp(56)));
            return new RecyclerListView.Holder(cell);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            UserCell cell = (UserCell) holder.itemView;
            TLRPC.Dialog dialog = searching ? searchResult.get(position) : dialogs.get(position);
            TLRPC.User user = MessagesController.getInstance(currentAccount).getUser(dialog.id);
            cell.setData(user, null, null, 0);
            cell.needDivider = position != getItemCount() - 1;
            cell.setWillNotDraw(!cell.needDivider);
        }
    }

    @Override
    public String getFragmentTag() {
        return "sendStars";
    }
}
