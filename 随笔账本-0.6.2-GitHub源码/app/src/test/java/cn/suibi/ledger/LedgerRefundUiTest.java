package cn.suibi.ledger;

import android.content.Context;
import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LedgerRefundUiTest {
    @Test public void manualRefundDraftRetainsTypeAndAmountAcrossRecreation() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context);
             ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class).setup()) {
            View root = window.get().findViewById(android.R.id.content);
            exact(root, "＋  记一笔").performClick();
            assertTrue(exact(root, "支出").isSelected());
            field(root, "支出金额，单位元").setText("28.30");
            exact(root, "退款").performClick();
            exact(root, "退还差价").performClick();
            window.recreate();

            root = window.get().findViewById(android.R.id.content);
            assertTrue(exact(root, "退款").isSelected());
            assertEquals("28.30", field(root, "退款金额，单位元").getText().toString());
            assertEquals("退还差价", field(root, "退款备注").getText().toString());
            exact(root, "保存记录").performClick();
            YearMonth month = YearMonth.now();
            List<Store.Entry> entries = store.month(month.getYear(), month.getMonthValue());
            assertEquals(1, entries.size());
            assertTrue(entries.get(0).refund);
            assertEquals(2830L, entries.get(0).cents);
            assertEquals("退还差价", entries.get(0).note);
        }
    }

    @Test public void refundReminderAndMonthDetailKeepRefundSeparateFromExpenseGroups() {
        Context context = RuntimeEnvironment.getApplication();
        long now = System.currentTimeMillis();
        try (Store store = new Store(context)) {
            store.addManual(1200, "餐饮", "便当", now - 1);
            long id = store.capture("支付宝", "refund-1", 1800, now, true);
            Intent reminder = new Intent(context, MainActivity.class).putExtra("entryId", id);
            try (ActivityController<MainActivity> window = Robolectric.buildActivity(MainActivity.class, reminder).setup()) {
                View root = window.get().findViewById(android.R.id.content);
                assertNotNull(exact(root, "编辑这笔退款"));
                assertEquals("18.00", field(root, "退款金额，单位元").getText().toString());
                field(root, "退款金额，单位元").setText("19.25");
                window.recreate();
                root = window.get().findViewById(android.R.id.content);
                assertEquals("19.25", field(root, "退款金额，单位元").getText().toString());
                exact(root, "保存记录").performClick();
                assertTrue(store.get(id).refund);
                assertEquals(1925L, store.get(id).cents);

                ListView list = findList(root);
                View header = list.getAdapter().getView(0, null, list);
                assertNotNull(exact(header, "-¥ 7.25"));
                assertNotNull(exact(header, "¥ 19.25"));
                assertNotNull(exact(header, "餐饮"));
                assertFalse(hasText(header, "未分类"));
                assertNotNull(exact(header, "待备注 1"));
                View refundRow = list.getAdapter().getView(1, null, list);
                assertNotNull(exact(refundRow, "+¥ 19.25"));
                assertNotNull(exact(refundRow, "补充退款备注"));
            }
        }
    }

    private static TextView exact(View root, String text) {
        ArrayList<View> found = new ArrayList<>();
        root.findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
        for (View view : found) {
            if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        }
        throw new AssertionError("Missing text: " + text);
    }

    private static boolean hasText(View root, String text) {
        ArrayList<View> found = new ArrayList<>();
        root.findViewsWithText(found, text, View.FIND_VIEWS_WITH_TEXT);
        return !found.isEmpty();
    }

    private static EditText field(View root, String description) {
        ArrayList<View> found = new ArrayList<>();
        root.findViewsWithText(found, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (View view : found) if (view instanceof EditText) return (EditText) view;
        throw new AssertionError("Missing field: " + description);
    }

    private static ListView findList(View root) {
        if (root instanceof ListView) return (ListView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); ++i) {
                ListView found = findList(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
}
