package cn.suibi.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static cn.suibi.ledger.QuickNotes.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class QuickNotesTest {
    private final LocalDate today = LocalDate.of(2026, 3, 10);
    private final ZoneId zone = ZoneId.of("America/New_York");
    private SQLiteDatabase db;

    @Before public void start() {
        db = SQLiteDatabase.create(null);
        db.execSQL("CREATE TABLE entries (quick_note_id INTEGER, note TEXT NOT NULL, occurred_at INTEGER NOT NULL, "
                + "is_income INTEGER NOT NULL, is_refund INTEGER NOT NULL)");
        createTables(db);
    }

    @After public void close() { db.close(); }

    @Test public void defaultsKeepTheirOriginalTextCategoryAndOrderWithinEachKind() {
        assertArrayEquals(new String[]{"早餐", "午饭", "晚饭", "买菜", "交通", "日用品"},
                texts(ranked(db, EXPENSE, today, zone)));
        assertArrayEquals(new String[]{"退货退款", "取消订单", "退还差价"},
                texts(ranked(db, REFUND, today, zone)));
        assertArrayEquals(new String[]{"工资", "奖金", "兼职", "其他收入"},
                texts(ranked(db, INCOME, today, zone)));
        assertEquals("居家", ranked(db, EXPENSE, today, zone).get(3).category);
        assertEquals("", ranked(db, REFUND, today, zone).get(0).category);
    }

    @Test public void ranksAllOptionsBeforeLimitingAndCountsSavedEntriesOnceInTenLocalDays() {
        for (int i = 0; i < 10; i++) save(db, EXPENSE, 0, "自定义" + i, "");
        long frequent = save(db, EXPENSE, 0, "咖啡", "餐饮");
        long start = today.minusDays(9).atStartOfDay(zone).toInstant().toEpochMilli();
        long end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        assertEquals(239, (end - start) / 3_600_000L); // The local period includes a DST transition.
        entry(EXPENSE, frequent, "午饭", start); // Linked label wins over coincidentally matching text.
        entry(EXPENSE, null, "咖啡", end - 1);
        entry(EXPENSE, null, "午饭", start);
        for (int i = 0; i < 4; i++) {
            entry(EXPENSE, null, "早餐", start - 1);
            entry(EXPENSE, null, "早餐", end);
            entry(EXPENSE, null, "午饭，加汤", start);
            entry(REFUND, null, "午饭", start);
            entry(INCOME, null, "午饭", start);
        }
        List<Item> shown = ranked(db, EXPENSE, today, zone);
        assertEquals(12, shown.size());
        assertEquals("咖啡", shown.get(0).label);
        assertEquals("午饭", shown.get(1).label);
        assertEquals("早餐", shown.get(2).label);
        assertEquals("晚饭", shown.get(3).label);
    }

    @Test public void renameKeepsLinkedHistoryAndDeleteLeavesTheOriginalNoteAlone() {
        long date = today.atStartOfDay(zone).toInstant().toEpochMilli();
        long id = save(db, EXPENSE, 0, "奶茶", "餐饮");
        entry(EXPENSE, id, "奶茶，少糖", date);
        assertEquals(id, save(db, EXPENSE, id, "饮品", "周末"));
        Item first = ranked(db, EXPENSE, today, zone).get(0);
        assertEquals("饮品", first.label);
        assertEquals("周末", first.category);
        // Names may repeat across transaction types but not inside a type.
        save(db, INCOME, 0, "饮品", "其他收入");
        assertThrows(IllegalArgumentException.class, () -> save(db, EXPENSE, 0, "　饮品　", ""));
        assertThrows(IllegalArgumentException.class, () -> save(db, EXPENSE, id, "午饭", ""));
        assertThrows(IllegalArgumentException.class, () -> save(db, EXPENSE, id, "　 ", ""));
        assertEquals("饮品", ranked(db, EXPENSE, today, zone).get(0).label);
        delete(db, id);
        try (Cursor c = db.rawQuery("SELECT quick_note_id, note FROM entries", null)) {
            assertTrue(c.moveToFirst());
            assertTrue(c.isNull(0));
            assertEquals("奶茶，少糖", c.getString(1));
        }
        assertEquals(6, ranked(db, EXPENSE, today, zone).size());
        assertTrue(save(db, EXPENSE, 0, "饮品", "") > id);
    }

    @Test public void editorAddsAnOptionAndSelectingItPassesItsIdLabelAndCategory() {
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = window.get();
            try (Store store = new Store(activity)) {
                LinearLayout parent = new LinearLayout(activity);
                parent.setOrientation(LinearLayout.VERTICAL);
                activity.setContentView(parent);
                final String[] picked = {""};
                final long[] pickedId = {0};
                QuickNotes.Pick pick = (id, label, category) -> {
                    picked[0] = label + "/" + category;
                    pickedId[0] = id;
                };
                Runnable refresh = () -> render(activity, parent, store, false, false, pick, () -> {});
                render(activity, parent, store, false, false, pick, refresh);
                assertTrue(button(parent, "管理快捷备注").performClick());
                AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
                menu.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                AlertDialog edit = ShadowAlertDialog.getLatestAlertDialog();
                List<EditText> fields = new ArrayList<>();
                inputs(edit.getWindow().getDecorView(), fields);
                fields.get(0).setText("下班打车");
                fields.get(1).setText("交通");
                edit.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                ShadowAlertDialog.getLatestAlertDialog().dismiss();
                assertTrue(button(parent, "下班打车").performClick());
                assertEquals("下班打车/交通", picked[0]);
                assertEquals("下班打车", label(store, pickedId[0]));
            }
        }
    }

    @Test public void anOptionOutsideTheVisibleTwelveCanBePickedAndPromotedByASavedEntry() {
        try (ActivityController<Activity> window = Robolectric.buildActivity(Activity.class).setup();
             Store store = new Store(window.get())) {
            Activity activity = window.get();
            SQLiteDatabase data = store.getWritableDatabase();
            for (int i = 0; i < 7; i++) save(data, EXPENSE, 0, "通勤" + i, "交通");
            LinearLayout parent = new LinearLayout(activity);
            parent.setOrientation(LinearLayout.VERTICAL);
            activity.setContentView(parent);
            final long[] selected = {0};
            render(activity, parent, store, false, false, (id, label, category) -> selected[0] = id, () -> {});
            ZoneId localZone = ZoneId.systemDefault();
            LocalDate day = LocalDate.now(localZone);
            assertFalse(java.util.Arrays.asList(texts(ranked(data, EXPENSE, day, localZone))).contains("通勤6"));
            assertTrue(button(parent, "管理快捷备注").performClick());
            AlertDialog menu = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals(13, menu.getListView().getAdapter().getCount());
            shadowOf(menu).clickOnItem(12);
            shadowOf(Looper.getMainLooper()).idle();
            AlertDialog action = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("填入此项", action.getListView().getAdapter().getItem(0));
            shadowOf(action).clickOnItem(0);
            shadowOf(Looper.getMainLooper()).idle();
            assertEquals("通勤6", label(store, selected[0]));
            assertFalse(java.util.Arrays.asList(texts(ranked(data, EXPENSE, day, localZone))).contains("通勤6"));
            store.addManual(1200, "交通", "通勤6，晚班", System.currentTimeMillis(), false, false, selected[0]);
            assertEquals("通勤6", ranked(data, EXPENSE, day, localZone).get(0).label);
        }
    }

    private static void inputs(View view, List<EditText> out) {
        if (view instanceof EditText) out.add((EditText) view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) inputs(group.getChildAt(i), out);
        }
    }

    private static View button(LinearLayout parent, String title) {
        ArrayList<View> matches = new ArrayList<>();
        parent.findViewsWithText(matches, title, View.FIND_VIEWS_WITH_TEXT);
        for (View v : matches) {
            if (v instanceof TextView && v.isClickable() && title.contentEquals(((TextView) v).getText())) return v;
        }
        throw new AssertionError("Missing button: " + title);
    }

    private static String[] texts(List<Item> options) {
        String[] result = new String[options.size()];
        for (int i = 0; i < result.length; i++) result[i] = options.get(i).label;
        return result;
    }

    private void entry(int kind, Long id, String note, long time) {
        ContentValues row = new ContentValues();
        row.put("quick_note_id", id);
        row.put("note", note);
        row.put("occurred_at", time);
        row.put("is_income", kind == INCOME);
        row.put("is_refund", kind == REFUND);
        db.insertOrThrow("entries", null, row);
    }
}
