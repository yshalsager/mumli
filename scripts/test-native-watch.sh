#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/android/app" "$tmp/dev/tinyasr/app"
printf '%s\n' 'package android.app; public class Application {public void onCreate(){}}' > "$tmp/android/app/Application.java"
printf '%s\n' 'package dev.tinyasr.app; class ModelStore {static void log(Object c,String s){}}' > "$tmp/dev/tinyasr/app/ModelStore.java"
cat > "$tmp/dev/tinyasr/app/Prefs.java" <<'JAVA'
package dev.tinyasr.app;
class Prefs {
 static String marker="previous native work"; static int deaths, takes; static boolean safe;
 Prefs(Object context){}
 String takeInflight(){takes++;String s=marker;marker=null;return s;}
 int bumpCrash(String s){return ++deaths;}
 void setSafeMode(boolean b){safe=b;} boolean safeMode(){return safe;}
 void markInflight(String s){marker=s;} void clearInflight(){marker=null;}
}
JAVA
cat > "$tmp/dev/tinyasr/app/WatchTest.java" <<'JAVA'
package dev.tinyasr.app;
class WatchTest {
 public static void main(String[] args) {
  new NativeWatch().onCreate(); NativeWatch.awaitReady();
  assert Prefs.takes==1 && Prefs.deaths==1 && !NativeWatch.safeMode();
  long file=NativeWatch.begin("file"), keyboard=NativeWatch.begin("keyboard");
  assert Prefs.marker.equals("file");
  // New activity/preferences instances do not consume the process's active marker.
  new Prefs(new Object());
  assert Prefs.takes==1 && Prefs.deaths==1;
  NativeWatch.end(file); assert Prefs.marker.equals("keyboard");
  NativeWatch.end(file); assert Prefs.marker.equals("keyboard");
  NativeWatch.end(keyboard); assert Prefs.marker==null;
  Prefs.marker="interrupted model load";
  new NativeWatch().onCreate(); NativeWatch.awaitReady();
  assert Prefs.deaths==2 && NativeWatch.safeMode();
  assert Prefs.marker==null;
  System.out.println("Process-only recovery, overlapping owners, independent cleanup and safe-mode checks passed");
 }
}
JAVA
javac -d "$tmp/classes" "$tmp/android/app/Application.java" "$tmp/dev/tinyasr/app/"*.java \
 "$root/app/src/main/java/dev/tinyasr/app/NativeWatch.java"
java -ea -cp "$tmp/classes" dev.tinyasr.app.WatchTest
