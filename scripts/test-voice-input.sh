#!/usr/bin/env bash
# Executes the compiled IME with lightweight widgets/recognizer; no device or native model.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
classes="$root/app/build/intermediates/javac/smallDebug/compileSmallDebugJavaWithJavac/classes"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
cp="$classes:$sdk/platforms/android-36/android.jar:$(< "$root/app/build/host-test-classpath.txt")"
mkdir -p "$tmp/android/content" "$tmp/android/view/inputmethod" "$tmp/android/view" "$tmp/android/widget" "$tmp/android/text" "$tmp/android/os" "$tmp/android/speech" "$tmp/dev/tinyasr/app"
printf '%s\n' 'package android.content; public class Context { public final String getString(int id){return "res_"+id;} public final String getString(int id,Object...args){return "res_"+id;} }' > "$tmp/android/content/Context.java"
printf '%s\n' 'package android.view; public class View { public static final int VISIBLE=0,GONE=8; boolean enabled=true; int visibility; CharSequence description; public void setEnabled(boolean v){enabled=v;} public boolean isEnabled(){return enabled;} public void setVisibility(int v){visibility=v;} public int getVisibility(){return visibility;} public void setContentDescription(CharSequence s){description=s;} public CharSequence getContentDescription(){return description;} }' > "$tmp/android/view/View.java"
printf '%s\n' 'package android.widget; public class TextView extends android.view.View { public TextView(android.content.Context c){} CharSequence text=""; public void setText(CharSequence s){text=s;} public void setText(int id){text="res_"+id;} public CharSequence getText(){return text;} public int length(){return text.length();} }' > "$tmp/android/widget/TextView.java"
printf '%s\n' 'package android.widget; public class Button extends TextView { public Button(android.content.Context c){super(c);} }' > "$tmp/android/widget/Button.java"
printf '%s\n' 'package android.text; public class TextUtils { public static boolean equals(CharSequence a,CharSequence b){return a==b || a!=null&&b!=null&&a.toString().contentEquals(b);} }' > "$tmp/android/text/TextUtils.java"
printf '%s\n' 'package android.os; public class Bundle { java.util.Map<String,java.util.ArrayList<String>> values=new java.util.HashMap<>(); public void putStringArrayList(String key,java.util.ArrayList<String> v){values.put(key,v);} public java.util.ArrayList<String> getStringArrayList(String key){return values.get(key);} }' > "$tmp/android/os/Bundle.java"
printf '%s\n' 'package android.view.inputmethod; public class EditorInfo { public int inputType,imeOptions,actionId,initialSelStart,initialSelEnd; public CharSequence actionLabel; }' > "$tmp/android/view/inputmethod/EditorInfo.java"
printf '%s\n' 'package android.speech; public class SpeechRecognizer { public int stops,cancels,destroys; public boolean failStop; public void stopListening(){stops++;if(failStop)throw new IllegalStateException("stop rejected");} public void cancel(){cancels++;} public void destroy(){destroys++;} }' > "$tmp/android/speech/SpeechRecognizer.java"
printf '%s\n' 'package dev.tinyasr.app; class Dropdown { boolean enabled; void setEnabled(boolean b){enabled=b;} }' > "$tmp/dev/tinyasr/app/Dropdown.java"
printf '%s\n' 'package android.os; public class Build { public static class VERSION { public static int SDK_INT=36; } }' > "$tmp/android/os/Build.java"
printf '%s\n' 'package android.os; public class PersistableBundle { public boolean sensitive; public void putBoolean(String key,boolean value){if(key.equals("android.content.extra.IS_SENSITIVE"))sensitive=value;} }' > "$tmp/android/os/PersistableBundle.java"
printf '%s\n' 'package android.content; public class ClipDescription { public android.os.PersistableBundle extras; public void setExtras(android.os.PersistableBundle value){extras=value;} }' > "$tmp/android/content/ClipDescription.java"
printf '%s\n' 'package android.content; public class ClipData { public CharSequence text; public ClipDescription description=new ClipDescription(); public static ClipData newPlainText(CharSequence label,CharSequence value){ClipData c=new ClipData();c.text=value.toString();return c;} public ClipDescription getDescription(){return description;} }' > "$tmp/android/content/ClipData.java"
printf '%s\n' 'package android.content; public class ClipboardManager { public boolean fail; public ClipData clip; public void setPrimaryClip(ClipData value){if(fail)throw new IllegalStateException("clipboard rejected");clip=value;} }' > "$tmp/android/content/ClipboardManager.java"
# R.jar's fields are all 0 (non-final resource ids), so every key id would match the first
# branch. Provide an R with the build's real, distinct ids; it shadows R.jar at runtime.
python3 - "$root/app/build/intermediates/runtime_symbol_list/smallDebug/processSmallDebugResources/R.txt" > "$tmp/dev/tinyasr/app/R.java" <<'PY'
import collections, sys
types = collections.defaultdict(list)
for line in open(sys.argv[1]):
    parts = line.split()
    if parts[0] == "int":
        types[parts[1]].append((parts[2], parts[3]))
print("package dev.tinyasr.app; public final class R {")
for kind, names in types.items():
    print(f" public static final class {kind} {{")
    for name, value in names:
        print(f"  public static int {name} = {value};")
    print(" }")
print("}")
PY
# Compile the test against the real Android signatures; the stand-ins are runtime-only.
javac -cp "$cp" -d "$tmp/test" "$root/tests/VoiceInputTest.java"
javac -d "$tmp/fakes" $(find "$tmp" -name '*.java')
java -ea -cp "$tmp/test:$tmp/fakes:$cp" dev.tinyasr.app.VoiceInputTest
