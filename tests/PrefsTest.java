package dev.tinyasr.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.lang.reflect.Proxy;
import java.util.*;

/** A failed Android commit updates memory even when it cannot update disk. */
public final class PrefsTest {
    static boolean writable = true;
    static final Map<String,Object> memory = new HashMap<>(), disk = new HashMap<>();
    static final Set<SharedPreferences.OnSharedPreferenceChangeListener> listeners = new HashSet<>();
    static SharedPreferences prefs;
    static SharedPreferences.Editor editor() {
        Map<String,Object> staged = new HashMap<>();
        return (SharedPreferences.Editor) Proxy.newProxyInstance(PrefsTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.Editor.class}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.startsWith("put")) { staged.put((String) args[0], args[1]); return proxy; }
            if (name.equals("remove")) { staged.put((String) args[0], null); return proxy; }
            if (name.equals("commit") || name.equals("apply")) {
                for (String key : staged.keySet()) {
                    if (staged.get(key) == null) memory.remove(key); else memory.put(key, staged.get(key));
                }
                if (writable) { disk.clear(); disk.putAll(memory); }
                for (String key : staged.keySet()) for (SharedPreferences.OnSharedPreferenceChangeListener l : listeners)
                    l.onSharedPreferenceChanged(prefs, key);
                return name.equals("commit") ? writable : null;
            }
            throw new AssertionError(name);
        });
    }
    public static void main(String[] args) {
        prefs = (SharedPreferences) Proxy.newProxyInstance(PrefsTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, values) -> {
            switch (method.getName()) {
                case "getString": case "getInt": case "getBoolean": return memory.getOrDefault(values[0], values[1]);
                case "edit": return editor();
                case "registerOnSharedPreferenceChangeListener": listeners.add((SharedPreferences.OnSharedPreferenceChangeListener)values[0]); return null;
                case "unregisterOnSharedPreferenceChangeListener": listeners.remove(values[0]); return null;
                default: throw new AssertionError(method.getName());
            }
        });
        Prefs first = new Prefs(new Context(prefs));
        int[] changes = {0};
        SharedPreferences.OnSharedPreferenceChangeListener listener = first.observeResults(() -> changes[0]++);
        assert first.saveResult("old result", "Live") && !first.hasUnsavedResult();
        writable = false;
        assert !first.saveResult("complete unsaved result", "Live");
        assert first.hasUnsavedResult() && first.lastText().equals("complete unsaved result");
        assert disk.get("last_text").equals("old result");
        Prefs replacement = new Prefs(new Context(prefs));
        assert replacement.hasUnsavedResult() && replacement.lastText().equals("complete unsaved result");
        assert changes[0] > 0;
        first.stopObservingResults(listener);
        int before = changes[0]; writable = true;
        assert replacement.saveResult(replacement.lastText(), replacement.lastMeta());
        assert !replacement.hasUnsavedResult() && changes[0] == before;
        int[] models={0};
        SharedPreferences.OnSharedPreferenceChangeListener observer=first.observeModels(()->models[0]++);
        first.modelsChanged(); replacement.modelsChanged();
        assert models[0]==2 : "replacement screen missed model completion";
        first.stopObservingResults(observer); replacement.modelsChanged(); assert models[0]==2;
        System.out.println("Transcript durability, retained text and lifecycle-bound result/model observation passed");
    }
}
