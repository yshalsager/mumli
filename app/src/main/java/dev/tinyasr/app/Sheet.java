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

    static void show(Context context, CharSequence title, CharSequence[] labels, Consumer<Integer> onPick) {
        BottomSheetDialog dialog = new BottomSheetDialog(context);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * context.getResources().getDisplayMetrics().density);
        column.setPadding(pad, pad, pad, pad);
        MaterialTextView heading = new MaterialTextView(context, null, com.google.android.material.R.attr.textAppearanceTitleMedium);
        heading.setText(title);
        androidx.core.view.ViewCompat.setAccessibilityHeading(heading, true);
        heading.setPadding(pad / 2, 0, pad / 2, pad / 2);
        column.addView(heading);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            MaterialButton row = new MaterialButton(context, null, androidx.appcompat.R.attr.borderlessButtonStyle);
            row.setText(labels[i]);
            row.setSingleLine(false);
            row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            row.setMinHeight((int) (48 * context.getResources().getDisplayMetrics().density));
            row.setOnClickListener(v -> { dialog.dismiss(); onPick.accept(index); });
            column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        android.widget.ScrollView scroll = new android.widget.ScrollView(context);
        scroll.addView(column);
        dialog.setContentView(scroll);
        androidx.core.view.ViewCompat.setAccessibilityPaneTitle(dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet), title);
        dialog.show();
    }
}
