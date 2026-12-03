package cn.suibi.ledger;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import java.util.ArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class LedgerUiTest {
    @Test
    public void paymentReminderOpensItsOwnEntryAndSavesSelectedPurpose() {
        Context context = RuntimeEnvironment.getApplication();
        long now = System.currentTimeMillis();
        try (Store store = new Store(context)) {
            long target = store.capture("微信", "target", 2850, now);
            long other = store.capture("微信", "other", 5200, now + 1);
            Intent reminder = new Intent(context, MainActivity.class).putExtra("entryId", target);
            try (ActivityController<MainActivity> window =
                         Robolectric.buildActivity(MainActivity.class, reminder).setup()) {
                MainActivity activity = window.get();
                assertEquals("28.50", input(activity, "支出金额，单位元").getText().toString());
                assertTrue(button(activity, "午饭").performClick());
                EditText note = input(activity, "用途备注");
                assertEquals("午饭", note.getText().toString());
                note.setText("午饭，和同事吃面");
                assertTrue(button(activity, "保存记录").performClick());
            }
            Store.Entry saved = store.get(target);
            assertEquals(2850, saved.cents);
            assertEquals("餐饮", saved.category);
            assertEquals("午饭，和同事吃面", saved.note);
            assertEquals("", store.get(other).note);
        }
    }

    @Test
    public void rotatingEditorRetainsUnsavedFieldsUntilExplicitSave() {
        Context context = RuntimeEnvironment.getApplication();
        try (Store store = new Store(context)) {
            long target = store.capture("支付宝", "rotation", 1690, System.currentTimeMillis());
            try (ActivityController<MainActivity> window = Robolectric.buildActivity(
                    MainActivity.class).setup()) {
                window.newIntent(new Intent(context, MainActivity.class).putExtra("entryId", target));
                MainActivity before = window.get();
                assertTrue(button(before, "买菜").performClick());
                input(before, "用途备注").setText("买菜，周末做饭");
                input(before, "支出金额，单位元").setText("17.90");
                Configuration rotated = new Configuration(before.getResources().getConfiguration());
                rotated.orientation = rotated.orientation == Configuration.ORIENTATION_LANDSCAPE
                        ? Configuration.ORIENTATION_PORTRAIT : Configuration.ORIENTATION_LANDSCAPE;
                window.configurationChange(rotated);

                MainActivity after = window.get();
                assertEquals("17.90", input(after, "支出金额，单位元").getText().toString());
                assertEquals("买菜，周末做饭", input(after, "用途备注").getText().toString());
                assertEquals(1690, store.get(target).cents);
                assertEquals("", store.get(target).note);
                assertTrue(button(after, "保存记录").performClick());
            }
            Store.Entry saved = store.get(target);
            assertEquals(1790, saved.cents);
            assertEquals("居家", saved.category);
            assertEquals("买菜，周末做饭", saved.note);
        }
    }

    private static EditText input(MainActivity activity, String description) {
        ArrayList<View> matches = new ArrayList<>();
        activity.findViewById(android.R.id.content).findViewsWithText(
                matches, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        for (View view : matches) {
            if (view instanceof EditText && description.contentEquals(view.getContentDescription())) {
                return (EditText) view;
            }
        }
        throw new AssertionError("Missing input: " + description);
    }

    private static View button(MainActivity activity, String text) {
        ArrayList<View> matches = new ArrayList<>();
        activity.findViewById(android.R.id.content).findViewsWithText(
                matches, text, View.FIND_VIEWS_WITH_TEXT);
        for (View view : matches) {
            if (view instanceof TextView && view.isClickable()
                    && text.contentEquals(((TextView) view).getText())) {
                return view;
            }
        }
        throw new AssertionError("Missing button: " + text);
    }
}
