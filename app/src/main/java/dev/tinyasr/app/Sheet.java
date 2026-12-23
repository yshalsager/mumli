package dev.tinyasr.app;

import android.content.Context;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.textview.MaterialTextView;

import androidx.core.util.Consumer;

/** A Material modal bottom sheet listing choices; the pick runs after the sheet is dismissed. */
final class Sheet {
    private Sheet() {}

    /** A padded vertical column that starts with title as an accessibility heading. */
    static LinearLayout column(Context context, CharSequence title) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        MaterialTextView heading = new MaterialTextView(context, null, com.google.android.material.R.attr.textAppearanceTitleMedium);
        heading.setText(title);
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        heading.setPadding(pad / 2, 0, pad / 2, pad / 2);
        column.addView(heading);
        return column;
    }

    /** Shows content in a modal bottom sheet announced as title. */
    static BottomSheetDialog dialog(Context context, CharSequence title, android.view.View content) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        dialog.setContentView(content);
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet), title);
        return dialog;
    }

    static void show(Context context, CharSequence title, CharSequence[] labels, Consumer<Integer> onPick) {
        show(context, title, labels, onPick, null);
    }

    /** onBack runs when the sheet is dismissed without a pick (Back, swipe down, tap outside), e.g. to reopen a parent list. */
    static void show(Context context, CharSequence title, CharSequence[] labels, Consumer<Integer> onPick, Runnable onBack) {
        LinearLayout column = column(context, title);
        BottomSheetDialog[] shown = new BottomSheetDialog[1];
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            MaterialButton row = new MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            row.setText(labels[i]);
            row.setSingleLine(false);
            row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            row.setMinHeight((int) (48 * context.getResources().getDisplayMetrics().density));
            row.setOnClickListener(v -> { shown[0].dismiss(); onPick.accept(index); });
            column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        scroll.addView(column);
        shown[0] = dialog(context, title, scroll);
        if (onBack != null) shown[0].setOnCancelListener(cancelled -> onBack.run());
        shown[0].show();
    }
}
