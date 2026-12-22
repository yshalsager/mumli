#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/src/android/"{content,res,net,system,util} "$tmp/src/android/content/res" "$tmp/src/dev/tinyasr/app" "$tmp/src/androidx/core/content"
cat > "$tmp/src/android/content/Context.java" <<'JAVA'
package android.content;
import java.io.*; import android.content.res.AssetManager;
public class Context {
 final File root, assets;
 public Context(File r,File a){root=r;assets=a;root.mkdirs();}
 public Context getApplicationContext(){return this;}
 public String getPackageName(){return "com.yshalsager.mumli.small";}
 public File getFilesDir(){return root;} public File getCacheDir(){return root;}
 public File getExternalFilesDir(String s){return root;}
 public ContentResolver getContentResolver(){return new ContentResolver();}
 public AssetManager getAssets(){return new AssetManager(assets);}
 public String getString(int id){return "string#"+id;}
}
JAVA
cat > "$tmp/src/android/content/ContentResolver.java" <<'JAVA'
package android.content;
import java.io.*; import android.net.Uri; import android.database.Cursor;
public class ContentResolver {
 public InputStream openInputStream(Uri u)throws IOException{return new FileInputStream(u.file);}
 public OutputStream openOutputStream(Uri u)throws IOException{return new FileOutputStream(u.file);}
 public Cursor query(Uri u,String[] p,String s,String[] a,String sort){return null;}
}
JAVA
cat > "$tmp/src/android/content/res/AssetManager.java" <<'JAVA'
package android.content.res; import java.io.*;
public class AssetManager {
 final File root; public AssetManager(File r){root=r;}
 public String[] list(String p)throws IOException {return new File(root,p).list();}
 public InputStream open(String p)throws IOException{return new FileInputStream(new File(root,p));}
}
JAVA
cat > "$tmp/src/android/net/Uri.java" <<'JAVA'
package android.net; import java.io.File;
public class Uri {
 public final File file; public Uri(File f){file=f;}
 public String getLastPathSegment(){return file.getName();} public String toString(){return file.toString();}
}
JAVA
cat > "$tmp/src/android/system/ErrnoException.java" <<'JAVA'
package android.system; public class ErrnoException extends Exception { public ErrnoException(Throwable e){super(e);} }
JAVA
cat > "$tmp/src/android/system/Os.java" <<'JAVA'
package android.system; import java.nio.file.*;
public class Os { public static void rename(String a,String b)throws ErrnoException {
 try{Files.move(Path.of(a),Path.of(b),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
 catch(Exception e){throw new ErrnoException(e);}
} }
JAVA
cat > "$tmp/src/android/util/Log.java" <<'JAVA'
package android.util; public class Log {
 public static int i(String t,String m){return 0;} public static int w(String t,String m){return 0;}
 public static int w(String t,String m,Throwable e){return 0;}
}
JAVA
cat > "$tmp/src/dev/tinyasr/app/TinyAsr.java" <<'JAVA'
package dev.tinyasr.app; class TinyAsr {
 static boolean valid=true; static int validations;
 static boolean nativeValidateModel(String p,boolean vad){validations++;return valid;}
}
JAVA
printf '%s\n' 'package dev.tinyasr.app; final class R {static final class string {static final int vad_ok=1, vad_missing=2;}}' > "$tmp/src/dev/tinyasr/app/R.java"
printf '%s\n' 'package dev.tinyasr.app; class NativeWatch {static java.util.concurrent.ExecutorService io=java.util.concurrent.Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r);t.setDaemon(true);return t;});static long begin(String s){return 1;}static void end(long n){}}' > "$tmp/src/dev/tinyasr/app/NativeWatch.java"
printf '%s\n' 'package dev.tinyasr.app; class Prefs {static final java.util.concurrent.atomic.AtomicInteger changes=new java.util.concurrent.atomic.AtomicInteger();Prefs(android.content.Context c){}void modelsChanged(){changes.incrementAndGet();}}' > "$tmp/src/dev/tinyasr/app/Prefs.java"
printf '%s\n' 'package androidx.core.content; public class FileProvider {public static android.net.Uri getUriForFile(android.content.Context c,String a,java.io.File f){throw new UnsupportedOperationException("Provider tested on Android");}}' > "$tmp/src/androidx/core/content/FileProvider.java"
javac -cp "$sdk/platforms/android-34/android.jar" -d "$tmp/classes" $(find "$tmp/src" -name '*.java') \
 "$root/app/src/main/java/dev/tinyasr/app/ModelStore.java" \
 "$root/app/src/main/java/dev/tinyasr/app/ModelCatalog.java" \
 "$root/app/src/main/java/dev/tinyasr/app/ShareFiles.java" "$root/tests/StorageTest.java"
java -ea -cp "$tmp/classes:$sdk/platforms/android-34/android.jar" dev.tinyasr.app.StorageTest "$tmp"
