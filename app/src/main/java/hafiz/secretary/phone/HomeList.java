package hafiz.secretary.phone;

import static android.Manifest.permission.READ_CONTACTS;
import static hafiz.secretary.phone.Directory.Entry;
import static hafiz.secretary.phone.Directory.Recent;
import static hafiz.secretary.phone.Page.*;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.CallLog.Calls;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

final class HomeList extends BaseAdapter {
    private static final DateTimeFormatter SHORT_DATE = DateTimeFormatter.ofPattern("EEE, MMM d");
    private static final DateTimeFormatter LONG_DATE = DateTimeFormatter.ofPattern("MMM d, yyyy");
    private static final int TYPE_CUSTOM = 0, TYPE_HEADING = 1, TYPE_CONTACT = 2, TYPE_RECENT = 3;
    private final MainActivity a;
    private final SharedPreferences favoriteNumbers;
    private final java.text.DateFormat timeFormat;
    private final ArrayList<RowItem> items = new ArrayList<>();

    private static final class RowItem {
        final int type;
        final Supplier<View> custom;
        final String heading;
        final int color;
        final Entry entry;
        final boolean showType, picking;
        final List<Recent> calls;
        final boolean spam;

        RowItem(Supplier<View> custom) {
            this.type = TYPE_CUSTOM; this.custom = custom;
            this.heading = null; this.color = 0; this.entry = null;
            this.showType = false; this.picking = false; this.calls = null; this.spam = false;
        }
        RowItem(String heading, int color) {
            this.type = TYPE_HEADING; this.custom = null;
            this.heading = heading; this.color = color; this.entry = null;
            this.showType = false; this.picking = false; this.calls = null; this.spam = false;
        }
        RowItem(Entry entry, boolean showType, boolean picking) {
            this.type = TYPE_CONTACT; this.custom = null;
            this.heading = null; this.color = 0; this.entry = entry;
            this.showType = showType; this.picking = picking; this.calls = null; this.spam = false;
        }
        RowItem(List<Recent> calls, boolean spam) {
            this.type = TYPE_RECENT; this.custom = null;
            this.heading = null; this.color = 0; this.entry = null;
            this.showType = false; this.picking = false; this.calls = calls; this.spam = spam;
        }
    }

    private static final class RowHolder {
        final LinearLayout row;
        final android.widget.FrameLayout avatarSlot;
        final TextView title, subtitle;
        final ImageView dirIcon, actionIcon;
        final View dirGap;
        RowHolder(LinearLayout row, android.widget.FrameLayout avatarSlot, TextView title,
                  TextView subtitle, ImageView dirIcon, View dirGap, ImageView actionIcon) {
            this.row = row; this.avatarSlot = avatarSlot; this.title = title;
            this.subtitle = subtitle; this.dirIcon = dirIcon; this.dirGap = dirGap; this.actionIcon = actionIcon;
        }
    }

    HomeList(MainActivity activity) {
        a = activity;
        favoriteNumbers = a.getSharedPreferences("favorite_numbers", android.content.Context.MODE_PRIVATE);
        timeFormat = DateFormat.getTimeFormat(a);
    }
    @Override public int getCount() { return items.size(); }
    @Override public Object getItem(int index) { return items.get(index); }
    @Override public long getItemId(int index) { return index; }
    @Override public int getViewTypeCount() { return 4; }
    @Override public int getItemViewType(int position) { return items.get(position).type; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return false; }
    @Override public View getView(int i, View old, ViewGroup parent) {
        RowItem item = items.get(i);
        if (item.type == TYPE_HEADING) {
            TextView title = old instanceof TextView ? (TextView) old : a.single("", 14, item.color, true);
            title.setPadding(a.dp(8), a.dp(10), 0, a.dp(5));
            title.setText(item.heading);
            title.setTextColor(item.color);
            return title;
        }
        if (item.type == TYPE_CONTACT) return bindContact(old, item.entry, item.showType, item.picking);
        if (item.type == TYPE_RECENT) return bindRecent(old, item.calls, item.spam);
        LinearLayout box = old instanceof LinearLayout ? (LinearLayout) old : a.column();
        box.removeAllViews();
        box.addView(item.custom.get(), a.margin(FILL, WRAP, 0, 2));
        return box;
    }

    private void addCustom(Supplier<View> view) { items.add(new RowItem(view)); }
    private void addHeading(String label, int color) { items.add(new RowItem(label, color)); }
    private void addContact(Entry e, boolean showType, boolean picking) { items.add(new RowItem(e, showType, picking)); }
    private void addRecent(List<Recent> calls, boolean spam) { items.add(new RowItem(calls, spam)); }

    void populate(int tab, boolean keypad, boolean picking, String query) {
        items.clear();
        if (keypad || picking || !query.isEmpty()) matches(keypad, picking, query);
        else if (tab == MainActivity.CONTACTS) contacts();
        else recents();
        notifyDataSetChanged();
    }

    private void matches(boolean keypad, boolean picking, String query) {
        if (keypad && query.isEmpty()) return;
        String digits = Numbers.clean(query), folded = Numbers.fold(query);
        List<Entry> results = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        for (Entry e : a.data.contacts) {
            if (picking && e.starred) continue;
            if (Numbers.match(e.folded, e.t9, e.number, folded, digits) && (!picking || seen.add(e.id))) {
                results.add(e);
                if (keypad && results.size() == 3) break;
            }
        }
        boolean valid = Numbers.callable(digits);
        if (keypad) {
            if (results.isEmpty() && valid) newContact(digits);
            for (int i = results.size() - 1; i >= 0; i--) {
                Entry e = results.get(i);
                addContact(e, true, false);
            }
            return;
        }
        if (!a.granted(READ_CONTACTS)) access();
        if (valid && !picking) {
            addCustom(() -> a.button(R.drawable.ic_dialpad, "Dial " + digits, a.card, a.primary, () -> a.dial(digits)));
            newContact(digits);
        }
        if (results.isEmpty() && a.granted(READ_CONTACTS))
            message(picking && query.isEmpty() ? "No more contacts to add" : "No matching contacts");
        for (Entry e : results) addContact(e, true, picking);
        if (!picking) {
            addCustom(() -> a.button(R.drawable.ic_search, "Search places in Maps", a.card, a.primary,
                    () -> a.launch(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query))))));
        }
    }

    private void newContact(String number) {
        addCustom(() -> {
            LinearLayout l = a.button(R.drawable.ic_person_add, "Create new contact", a.card, a.primary, () -> a.create(number));
            l.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            a.pad(l, 16, 0);
            ((LinearLayout.LayoutParams) l.getChildAt(1).getLayoutParams()).width = a.dp(16);
            return l;
        });
    }

    private void contacts() {
        newContact("");
        if (!a.granted(READ_CONTACTS)) { access(); return; }
        if (a.data.contactsFailed) { message("Couldn’t read contacts"); return; }
        if (a.data.me != null) addContact(a.data.me, true, false);
        if (a.data.contacts.isEmpty()) message("No contacts with phone numbers yet");
        String last = "";
        for (Entry e : a.data.contacts) {
            String initial = AvatarColors.initial(e.name);
            if (!initial.equals(last)) {
                addHeading(initial, a.primary);
                last = initial;
            }
            addContact(e, false, false);
        }
    }

    private void access() {
        addCustom(() -> prompt(R.drawable.ic_group, "Find people on your phone",
                "Allow contact access to see names, favorites and matching numbers.", "Allow contacts", a::askContacts));
    }

    void populateFavorites() {
        items.clear();
        favorites();
        if (!a.granted(READ_CONTACTS)) access();
        notifyDataSetChanged();
    }

    private void favorites() {
        Map<Long, List<Entry>> groups = new LinkedHashMap<>();
        List<Entry> frequent = new ArrayList<>();
        if (a.granted(READ_CONTACTS)) for (Entry e : a.data.contacts) {
            if (e.starred) groups.computeIfAbsent(e.id, id -> new ArrayList<>()).add(e);
            else if (e.number.equals(a.data.lastDialed.get(e.id))) frequent.add(e);
        }
        List<List<Entry>> favorites = new ArrayList<>(groups.values());
        favorites.add(0, java.util.Collections.singletonList(SecretaryStore.ASSISTANT));
        for (int i = 0; i < favorites.size(); i += 3) {
            int start = i;
            addCustom(() -> favoriteRow(favorites, start));
        }
        if (!a.granted(READ_CONTACTS)) return;
        addHeading("Frequently dialed", a.soft);
        if (frequent.isEmpty()) {
            message(a.canReadCalls() ? "People you call often will appear here."
                    : "Allow call history access to see frequent contacts.");
        } else {
            frequent.sort(Comparator.comparingInt(e -> -a.data.frequency.get(e.id)));
            for (Entry e : frequent.subList(0, Math.min(frequent.size(), 6)))
                addContact(e, true, false);
        }
    }

    private Entry favoriteTarget(List<Entry> choices) {
        if (choices.size() == 1) return choices.get(0);
        long id = choices.get(0).id;
        String saved = favoriteNumbers.getString(String.valueOf(id), null);
        for (Entry entry : choices) if (entry.number.equals(saved)) return entry;
        for (Entry entry : choices) if (entry.preferred) return entry;
        for (Entry entry : choices) if (entry.number.equals(a.data.lastDialed.get(id))) return entry;
        return null;
    }

    private View favoriteRow(List<List<Entry>> favorites, int start) {
        LinearLayout line = a.row();
        a.pad(line, 0, 4);
        for (int j = 0; j < 3; j++) {
            LinearLayout tile = a.column();
            tile.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams lp = a.grow(0, WRAP);
            lp.setMargins(a.dp(j == 0 ? 0 : 6), 0, a.dp(j == 2 ? 0 : 6), 0);
            line.addView(tile, lp);
            if (start + j >= favorites.size()) continue;
            List<Entry> choices = favorites.get(start + j);
            Entry target = favoriteTarget(choices);
            Entry e = target == null ? choices.get(0) : target;
            String label = target == null ? choices.size() + " numbers" : e.label;
            a.pad(tile, 6, 12);
            tile.addView(avatar(e, 64, false, false), a.size(64, 64));
            tile.addView(new View(a), a.size(1, 8));
            tile.addView(a.center(e == SecretaryStore.ASSISTANT ? "Secretary" : e.name, 14, a.ink, true), a.size(FILL, WRAP));
            tile.addView(a.center(label, 12, a.soft, true), a.size(FILL, WRAP));
            tile.setContentDescription("Call " + e.name + ", " + label);
            if (e == SecretaryStore.ASSISTANT) {
                tile.setContentDescription("Call Secretary Personal AI");
                a.tap(tile, a.card, 24, a::callSecretary);
                continue;
            }
            a.tap(tile, a.card, 24, () -> {
                if (target == null) chooseNumber(choices, false);
                else a.place(e.number);
            });
            tile.setOnLongClickListener(v -> {
                if (choices.size() > 1) chooseNumber(choices, true);
                else a.details(e, null);
                return true;
            });
        }
        return line;
    }

    private void chooseNumber(List<Entry> choices, boolean details) {
        String[] labels = choices.stream().map(e -> e.label + " · " + a.data.format(e.number))
                .toArray(String[]::new);
        new AlertDialog.Builder(a).setTitle(choices.get(0).name)
                .setItems(labels, (dialog, index) -> {
                    Entry selected = choices.get(index);
                    if (details) a.details(selected, null);
                    else {
                        remember(selected);
                        a.place(selected.number);
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    void remember(Entry entry) {
        favoriteNumbers.edit().putString(String.valueOf(entry.id), entry.number).apply();
        a.refresh(false);
    }

    private void recents() {
        List<Recent> timeline = SecretaryStore.calls(a);
        boolean available = a.canReadCalls() && a.isDefault() && !a.data.callsFailed;
        if (available) {
            timeline.addAll(a.data.recents);
            timeline.sort((x, y) -> Long.compare(y.time, x.time));
        }
        if (!a.isDefault()) {
            addCustom(() -> prompt(R.drawable.ic_schedule, "Your calls in one place",
                    "Set this app as your default dialer to see call history and answer incoming calls.",
                    "Set as default", a::setup));
            if (timeline.isEmpty()) return;
        }
        Intent settings = a.alertSettings();
        if (settings != null)
            addCustom(() -> a.button(R.drawable.ic_call, "Review incoming call alerts",
                    a.dangerBg, a.danger, () -> a.launch(settings)));
        if (a.isDefault() && !a.canReadCalls()) {
            addCustom(() -> prompt(R.drawable.ic_schedule, "Show recent calls",
                    "Allow call history access to see your calls here.", "Allow access", a::setup));
            if (timeline.isEmpty()) return;
        }
        if (a.data.callsFailed) message("Couldn’t read call history");
        ZoneId zone = ZoneId.systemDefault();
        LocalDate today = LocalDate.now(zone), yesterday = today.minusDays(1), previous = null;
        int before = items.size();
        List<Recent> stack = null;
        boolean previousSpam = false;
        for (Recent call : timeline) {
            boolean spam = call.entry != SecretaryStore.ASSISTANT && (a.flagged(call.entry.number) || call.type == Calls.BLOCKED_TYPE);
            if (a.filter == 1 && call.type != Calls.MISSED_TYPE || a.filter == 2 && !spam) continue;
            LocalDate day = Instant.ofEpochMilli(call.time).atZone(zone).toLocalDate();
            if (!day.equals(previous)) {
                String label = day.equals(today) ? "Today" : day.equals(yesterday) ? "Yesterday"
                        : day.format(day.getYear() == today.getYear() ? SHORT_DATE : LONG_DATE);
                addHeading(label, a.soft);
                previous = day;
                stack = null;
            }
            // Group adjacent calls in the filtered timeline, keeping private callers separate.
            if (stack == null || spam != previousSpam || !sameCaller(stack.get(0), call)) {
                List<Recent> group = new ArrayList<>();
                addRecent(group, spam);
                stack = group;
                previousSpam = spam;
            }
            stack.add(call);
        }
        if (items.size() == before) {
            String[] labels = {"No recent calls", "No missed calls", "No spam or blocked calls"};
            String[] body = {"Use the keypad to make your first call.", "You’re all caught up.",
                    "Numbers you mark as spam and blocked calls appear here."};
            addCustom(() -> prompt(a.filter == 2 ? R.drawable.ic_report : R.drawable.ic_schedule,
                    labels[a.filter], body[a.filter], null, null));
        }
    }

    private boolean sameCaller(Recent one, Recent two) {
        Entry x = one.entry, y = two.entry;
        if (x == SecretaryStore.ASSISTANT) return x == y;
        if (x.number.isEmpty() || y.number.isEmpty()) return false;
        if ((one.type == Calls.BLOCKED_TYPE) != (two.type == Calls.BLOCKED_TYPE)) return false;
        if (x.id != 0 || y.id != 0) return x.id == y.id;
        return a.data.flagKey(x.number).equals(a.data.flagKey(y.number));
    }

    private void history(List<Recent> calls) {
        if (calls.size() == 1) {
            a.details(calls.get(0).entry, calls.get(0));
            return;
        }
        String[] rows = new String[calls.size()];
        for (int i = 0; i < calls.size(); i++) {
            Recent call = calls.get(i);
            String when = timeFormat.format(new Date(call.time));
            rows[i] = call.direction() + "  ·  " + when + "  ·  " + a.data.format(call.entry.number);
        }
        new AlertDialog.Builder(a).setTitle(calls.get(0).entry.name + " (" + calls.size() + ")")
                .setItems(rows, (dialog, index) -> {
                    Recent selected = calls.get(index);
                    a.details(selected.entry, selected);
                }).setNegativeButton("Close", null).show();
    }

    private LinearLayout createRowView(boolean withDirection) {
        LinearLayout box = a.column();
        LinearLayout row = a.row();
        row.setPadding(a.dp(16), a.dp(5), a.dp(8), a.dp(5));
        row.setMinimumHeight(a.dp(68));
        android.widget.FrameLayout avatarSlot = new android.widget.FrameLayout(a);
        row.addView(avatarSlot, a.size(40, 40));
        LinearLayout info = a.column();
        a.pad(info, 12, 2);
        TextView title = a.single("", 16, a.ink, true);
        title.setPadding(0, 0, 0, a.dp(2));
        info.addView(title);
        TextView subtitle = a.single("", 14, a.soft, false);
        ImageView dirIcon = null;
        View dirGap = null;
        if (withDirection) {
            LinearLayout detail = a.row();
            dirIcon = a.image(R.drawable.ic_call_received, a.primary);
            dirGap = new View(a);
            detail.addView(dirIcon, a.size(15, 15));
            detail.addView(dirGap, a.size(4, 1));
            detail.addView(subtitle);
            info.addView(detail);
        } else {
            info.addView(subtitle);
        }
        row.addView(info, a.grow(0, WRAP));
        ImageView actionIcon = a.image(R.drawable.ic_call, a.primary);
        row.addView(actionIcon, a.size(48, 48));
        box.addView(row, a.margin(FILL, WRAP, 0, 2));
        box.setTag(new RowHolder(row, avatarSlot, title, subtitle, dirIcon, dirGap, actionIcon));
        return box;
    }

    private View bindRecent(View old, List<Recent> calls, boolean spam) {
        LinearLayout box = old instanceof LinearLayout && old.getTag() instanceof RowHolder
                ? (LinearLayout) old : createRowView(true);
        RowHolder h = (RowHolder) box.getTag();
        Recent call = calls.get(0);
        Entry e = call.entry;
        boolean missed = call.type == Calls.MISSED_TYPE;
        boolean outgoing = call.type == Calls.OUTGOING_TYPE;
        String title = call.type == Calls.BLOCKED_TYPE ? "Blocked call" : spam ? "Marked as spam"
                : (e.id == 0 && e.name.equals(e.number) && !e.number.isEmpty() ? a.data.format(e.number) : e.name);
        if (calls.size() > 1) title += " (" + calls.size() + ")";
        h.title.setText(title);
        h.title.setTextColor(missed || spam ? a.danger : a.ink);
        h.avatarSlot.removeAllViews();
        h.avatarSlot.addView(avatar(e, 40, missed || spam, spam), a.size(40, 40));
        if (!spam) {
            h.dirIcon.setVisibility(View.VISIBLE);
            h.dirGap.setVisibility(View.VISIBLE);
            int icon = missed ? R.drawable.ic_call_missed : outgoing ? R.drawable.ic_call_made : R.drawable.ic_call_received;
            h.dirIcon.setImageResource(icon);
            h.dirIcon.setColorFilter(missed ? a.danger : outgoing ? 0xff2b9447 : a.primary);
        } else {
            h.dirIcon.setVisibility(View.GONE);
            h.dirGap.setVisibility(View.GONE);
        }
        String when = timeFormat.format(new Date(call.time));
        String subtitle = spam && !e.number.isEmpty() ? a.data.format(e.number) : call.direction();
        if (calls.size() > 1 && !spam) {
            int missedCount = 0;
            boolean mixedNumbers = false;
            for (Recent r : calls) {
                if (r.type == Calls.MISSED_TYPE) missedCount++;
                if (!r.entry.number.equals(e.number)) mixedNumbers = true;
            }
            if (missedCount > 0) subtitle = missedCount + " missed";
            if (mixedNumbers) subtitle += " · " + e.label;
        }
        h.subtitle.setText(subtitle + " · " + when);
        if (e == SecretaryStore.ASSISTANT) {
            h.actionIcon.setVisibility(View.VISIBLE);
            h.actionIcon.setImageResource(R.drawable.ic_call);
            h.actionIcon.setColorFilter(a.primary);
            h.actionIcon.setContentDescription("Call Secretary Personal AI");
            a.tap(h.actionIcon, android.graphics.Color.TRANSPARENT, 32, a::callSecretary);
            a.tap(h.row, a.card, 24, a::callSecretary);
            return box;
        }
        if (!e.number.isEmpty()) {
            if (spam && call.type != Calls.BLOCKED_TYPE) {
                h.actionIcon.setVisibility(View.VISIBLE);
                h.actionIcon.setImageResource(R.drawable.ic_block);
                h.actionIcon.setColorFilter(a.soft);
                h.actionIcon.setContentDescription("Block number");
                a.tap(h.actionIcon, android.graphics.Color.TRANSPARENT, 32, () -> a.block(e.number));
            } else if (!spam) {
                h.actionIcon.setVisibility(View.VISIBLE);
                h.actionIcon.setImageResource(R.drawable.ic_call);
                h.actionIcon.setColorFilter(a.primary);
                h.actionIcon.setContentDescription("Call " + e.name);
                a.tap(h.actionIcon, android.graphics.Color.TRANSPARENT, 32, () -> a.place(e.number));
            } else {
                h.actionIcon.setVisibility(View.GONE);
            }
        } else {
            h.actionIcon.setVisibility(View.GONE);
        }
        a.tap(h.row, a.card, 24, () -> history(calls));
        return box;
    }

    private View bindContact(View old, Entry e, boolean type, boolean picking) {
        LinearLayout box = old instanceof LinearLayout && old.getTag() instanceof RowHolder
                ? (LinearLayout) old : createRowView(false);
        RowHolder h = (RowHolder) box.getTag();
        h.title.setText(e.name);
        h.title.setTextColor(a.ink);
        h.avatarSlot.removeAllViews();
        h.avatarSlot.addView(avatar(e, 40, false, false), a.size(40, 40));
        String description = (type ? e.label + " · " : "") + a.data.format(e.number);
        h.subtitle.setText(description);
        if (e != a.data.me) {
            h.actionIcon.setVisibility(View.VISIBLE);
            if (picking) {
                h.actionIcon.setImageResource(R.drawable.ic_star_border);
                h.actionIcon.setColorFilter(a.primary);
                h.actionIcon.setContentDescription(null);
                h.actionIcon.setBackground(null);
                h.actionIcon.setOnClickListener(null);
                h.actionIcon.setClickable(false);
            } else {
                h.actionIcon.setImageResource(R.drawable.ic_call);
                h.actionIcon.setColorFilter(a.primary);
                h.actionIcon.setContentDescription("Call " + e.name);
                a.tap(h.actionIcon, android.graphics.Color.TRANSPARENT, 32, () -> a.place(e.number));
            }
        } else {
            h.actionIcon.setVisibility(View.GONE);
        }
        h.row.setMinimumHeight(a.dp(type ? 68 : 60));
        a.tap(h.row, e == a.data.me ? a.panel : a.card, 24, () -> {
            if (picking) a.star(e.id, true); else a.details(e, null);
        });
        return box;
    }

    private View avatar(Entry e, int size, boolean alert, boolean spam) {
        if (e == SecretaryStore.ASSISTANT) {
            ImageView bot = new ImageView(a);
            bot.setImageResource(R.drawable.ic_secretary);
            return bot;
        }
        View avatar;
        int background;
        if (spam || (alert && e.id == 0)) {
            avatar = a.image(spam ? R.drawable.ic_report : R.drawable.ic_call_missed, a.danger);
            background = a.dangerBg;
        } else if (e.id == 0) {
            avatar = a.image(R.drawable.ic_person, a.selectedText);
            background = a.selection;
        } else {
            String initial = AvatarColors.initial(e.name);
            background = a.contactColors().background(e.id);
            avatar = a.center(initial, size == 40 ? 17 : 26, AvatarColors.foreground(background), size == 40);
        }
        avatar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        avatar.setBackground(a.shape(background, size));
        return spam ? avatar : a.photos.avatar(a, avatar, e.photo, size);
    }

    private void message(String label) {
        addCustom(() -> {
            TextView message = a.text(label, 16, a.soft, false);
            a.pad(message, 16, 32);
            message.setGravity(Gravity.CENTER);
            return message;
        });
    }

    private View prompt(int icon, String title, String subtitle, String action, Runnable onClick) {
        LinearLayout box = a.column();
        box.setGravity(Gravity.CENTER);
        a.pad(box, 20, 40);
        ImageView badge = a.image(icon, a.primary);
        badge.setBackground(a.shape(a.high, 32));
        box.addView(badge, a.size(60, 60));
        TextView heading = a.text(title, 20, a.ink, true);
        heading.setGravity(Gravity.CENTER);
        box.addView(heading, a.margin(FILL, WRAP, 0, 12));
        TextView body = a.text(subtitle, 15, a.soft, false);
        body.setLineSpacing(a.dp(3), 1f);
        body.setGravity(Gravity.CENTER);
        box.addView(body);
        if (action != null) {
            LinearLayout b = a.button(0, action, BLUE, WHITE, onClick);
            a.pad(b, 24, 0);
            box.addView(b, a.margin(WRAP, 48, 0, 20));
        }
        return box;
    }
}
