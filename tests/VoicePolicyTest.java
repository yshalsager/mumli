package dev.tinyasr.app;

import android.text.InputType;
import android.view.inputmethod.InputConnection;
import java.lang.reflect.Proxy;

public final class VoicePolicyTest {
    static InputConnection editor() {
        return (InputConnection) Proxy.newProxyInstance(VoicePolicyTest.class.getClassLoader(),
                new Class<?>[]{InputConnection.class}, (proxy, method, args) -> null);
    }
    public static void main(String[] args) {
        assert !VoiceInputService.sensitive(InputType.TYPE_CLASS_TEXT);
        assert !VoiceInputService.sensitive(InputType.TYPE_CLASS_NUMBER);
        assert VoiceInputService.sensitive(InputType.TYPE_NULL);
        for (int variation : new int[]{InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD}) {
            assert VoiceInputService.sensitive(InputType.TYPE_CLASS_TEXT | variation);
        }
        assert VoiceInputService.sensitive(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        InputConnection original = editor(), other = editor();
        VoiceInputService.Binding request = new VoiceInputService.Binding(original, 1);
        assert request.accepts(original, 1);
        assert !request.accepts(other, 1) : "late result could reach another editor";
        assert !request.accepts(original, 2) : "restart accepted stale result";
        assert !request.accepts(null, 1);
        request.valid = false;
        assert !request.accepts(original, 1) : "Cancel accepted a final result";
        System.out.println("Voice IME password filtering, editor identity/epoch and cancellation policy passed");
    }
}
