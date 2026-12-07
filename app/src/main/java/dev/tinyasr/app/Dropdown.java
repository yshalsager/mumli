package dev.tinyasr.app;

import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import androidx.core.util.Consumer;

/** Material exposed dropdown with the small Spinner-like surface MainActivity relies on. */
final class Dropdown {
    private final TextInputLayout layout;
    private final MaterialAutoCompleteTextView view;
    private List<String> items = new ArrayList<>();
    private int position = -1;
    private final Consumer<Integer> onUserPick;

    /** @param onUserPick runs only when the user picks an entry, never for programmatic selection. */
    Dropdown(TextInputLayout layout, MaterialAutoCompleteTextView view, Consumer<Integer> onUserPick) {
        this.layout = layout;
        this.view = view;
        this.onUserPick = onUserPick;
        view.setOnItemClickListener((parent, v, index, id) -> { position = index; onUserPick.accept(index); });
    }

    void setItems(List<String> list) {
        items = new ArrayList<>(list);
        position = -1;
        view.setSimpleItems(items.toArray(new String[0]));
        view.setText("", false);
    }

    void setSelection(int index) {
        position = index >= 0 && index < items.size() ? index : -1;
        view.setText(position < 0 ? "" : items.get(position), false);
    }

    /** Selects like a user tap (runs the pick callback); used by tests. */
    void pick(int index) { setSelection(index); onUserPick.accept(index); }

    int selectedPosition() { return position; }

    String selectedItem() { return position < 0 ? null : items.get(position); }

    void setEnabled(boolean enabled) { layout.setEnabled(enabled); view.setEnabled(enabled); }
}
