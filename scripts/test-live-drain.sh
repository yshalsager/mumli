#!/usr/bin/env bash
# Executes the compiled MainActivity's real queued-chunk callback with a fake native backend.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
classes="$root/app/build/intermediates/javac/smallDebug/compileSmallDebugJavaWithJavac/classes"
[ -f "$classes/dev/tinyasr/app/MainActivity.class" ] || { echo 'Compile small debug Java first' >&2; exit 1; }
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/dev/tinyasr/app"
cat > "$tmp/dev/tinyasr/app/TinyAsr.java" <<'JAVA'
package dev.tinyasr.app;
class TinyAsr {
 static int pushes;
 static long load(String m,String v){return 42;}
 static int nativeLangCount(long h){return 1;} static String nativeLang(long h,int i){return "en";}
 static String nativeSessionPush(long h,float[] pcm,int n){assert h==77;pushes++;return "[]";}
 static void nativeFree(long h){}
}
JAVA
cat > "$tmp/dev/tinyasr/app/FileTask.java" <<'JAVA'
package dev.tinyasr.app;
class FileTask {
 Transcriber.Cancellation job; java.io.File pending,source; Transcriber.Result result;
 String meta,error,drainedText,drainedError; long liveResultVersion; int percent=-1; boolean finished,drainingLive; Runnable changed;
 boolean busy(){return job!=null&&!finished;} boolean waiting(){return pending!=null;}
 String status(){return "pending";} void emit(){if(changed!=null)changed.run();}
 void queue(java.io.File file){pending=source=file;job=new Transcriber.Cancellation();if(changed!=null)changed.run();}
 void start(java.io.File pack,String wanted){throw new AssertionError("cold file started before readiness");}
 void reject(String reason){throw new AssertionError(reason);}
 void copy(android.net.Uri uri,String name){throw new AssertionError("unexpected copy");}
 void cancel(){if(job!=null)job.cancelled=true;pending=null;finished=true;}
 void consume(){job=null;finished=false;drainedText=drainedError=null;}
 void liveResult(String text,String error){drainedText=text;drainedError=error;liveResultVersion++;emit();}
}
JAVA
cat > "$tmp/dev/tinyasr/app/LiveDrainTest.java" <<'JAVA'
package dev.tinyasr.app;
import java.lang.reflect.*; import java.util.concurrent.*; import java.util.concurrent.atomic.*;
class LiveDrainTest {
 static void field(Object target,String name,Object value)throws Exception {
  Field f=MainActivity.class.getDeclaredField(name);f.setAccessible(true);f.set(target,value);
 }
 static java.io.File root;
 public static class Harness extends MainActivity {
  boolean destroyed; String shown, failure;
  @Override void onResult(String text,String meta){shown=text;}
  @Override void fail(String error){failure=error;}
  @Override void updateButtons(){}
  @Override public boolean isDestroyed(){return destroyed;}
  @Override public boolean isFinishing(){return false;}
  @Override public java.io.File getCacheDir(){return root;}
  @Override public java.io.File getFilesDir(){return root;}
 }
 public static void main(String[] args)throws Exception {
  root=new java.io.File(args[0]);
  Field unsafe=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");unsafe.setAccessible(true);
  MainActivity view=(MainActivity)((sun.misc.Unsafe)unsafe.get(null)).allocateInstance(MainActivity.class);
  AtomicInteger queued=new AtomicInteger(); field(view,"liveQueued",queued);
  field(view,"live",true);field(view,"liveSession",77L);field(view,"liveGeneration",1L);
  ModelStore.dirPath=new java.io.File(args[0]);
  CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1),done=new CountDownLatch(1);
  Engine.get().submit("fake.tzf",h->{entered.countDown();if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError();},e->{});
  assert entered.await(5,TimeUnit.SECONDS);
  Method chunk=MainActivity.class.getDeclaredMethod("onLiveChunk",long.class,byte[].class,int.class,float.class);
  chunk.setAccessible(true);chunk.invoke(view,1L,new byte[3200],3200,0f);
  assert queued.get()==1;
  field(view,"live",false); // Stop closes capture while this chunk still awaits its native owner.
  Engine.get().submit(null,h->{},e->done.countDown());release.countDown();
  assert done.await(5,TimeUnit.SECONDS);
  assert TinyAsr.pushes==1 : "Stop discarded captured audio";
  assert queued.get()==0;
  CountDownLatch nextEntered=new CountDownLatch(1),nextRelease=new CountDownLatch(1),nextDone=new CountDownLatch(1);
  Engine.get().submit(null,h->{nextEntered.countDown();if(!nextRelease.await(5,TimeUnit.SECONDS))throw new AssertionError();},e->{});
  assert nextEntered.await(5,TimeUnit.SECONDS);
  field(view,"live",true);field(view,"liveGeneration",2L); // Deliberately reuse native pointer 77.
  chunk.invoke(view,1L,new byte[3200],3200,0f);
  assert queued.get()==0 : "old microphone read entered the next recording";
  chunk.invoke(view,2L,new byte[3200],3200,0f);assert queued.get()==1;
  field(view,"liveGeneration",3L);
  Engine.get().submit(null,h->{},e->nextDone.countDown());nextRelease.countDown();
  assert nextDone.await(5,TimeUnit.SECONDS);
  assert queued.get()==0 && TinyAsr.pushes==1 : "queued old-generation audio reached reused pointer";
  CountDownLatch currentDone=new CountDownLatch(1);
  chunk.invoke(view,3L,new byte[3200],3200,0f);
  Engine.get().submit(null,h->{},e->currentDone.countDown());assert currentDone.await(5,TimeUnit.SECONDS);
  assert TinyAsr.pushes==2 : "current recording audio was rejected";
  Harness cold=(Harness)((sun.misc.Unsafe)unsafe.get(null)).allocateInstance(Harness.class);
  field(cold,"visible",true); field(cold,"busy",true);
  Method transcribe=MainActivity.class.getDeclaredMethod("transcribe",java.io.File.class);transcribe.setAccessible(true);
  java.io.File audio=java.io.File.createTempFile("cold-share-",".audio",root);
  FileTask files=new FileTask();files.queue(audio);field(cold,"files",files);
  transcribe.invoke(cold,audio);
  Field pending=MainActivity.class.getDeclaredField("pendingAudio");pending.setAccessible(true);
  assert pending.get(cold)==audio : "cold share was not deferred for catalogue readiness";
  field(cold,"pendingLiveStart",true);
  Method resume=MainActivity.class.getDeclaredMethod("resumePendingWork");resume.setAccessible(true);
  resume.invoke(cold);
  Field pendingLive=MainActivity.class.getDeclaredField("pendingLiveStart");pendingLive.setAccessible(true);
  assert pendingLive.getBoolean(cold) : "permission result bypassed catalogue gate";
  field(cold,"catalogReady",true);field(cold,"languageLoading",true);resume.invoke(cold);
  assert pendingLive.getBoolean(cold) : "permission result bypassed language gate";
  field(cold,"visible",false);cold.destroyed=true;
  transcribe.invoke(cold,audio);assert !audio.exists();
  Field busy=MainActivity.class.getDeclaredField("busy");busy.setAccessible(true);
  assert !busy.getBoolean(cold) : "background completion left controls busy";
  cold.destroyed=false;
  Transcriber.Cancellation failedSave=new Transcriber.Cancellation();field(cold,"fileJob",failedSave);
  Method finished=MainActivity.class.getDeclaredMethod("finishFile",Transcriber.Cancellation.class,java.io.File.class,
      Transcriber.Result.class,String.class,String.class);finished.setAccessible(true);
  finished.invoke(cold,failedSave,audio,new Transcriber.Result("complete new text","en",1,1),"File","could not save transcript");
  assert "complete new text".equals(cold.shown) && cold.failure.contains("could not save");
  java.io.File snapshots=new java.io.File(root,"export-snapshots");assert snapshots.mkdirs();
  java.io.File retry=new java.io.File(snapshots,"retry.txt");java.nio.file.Files.writeString(retry.toPath(),"keep this");
  Method document=MainActivity.class.getDeclaredMethod("handleDocumentResult",int.class,int.class,android.content.Intent.class);document.setAccessible(true);
  field(cold,"pendingSave",retry.getAbsolutePath());field(cold,"pendingSaveDisposable",false);
  document.invoke(cold,1004,0,null);assert retry.exists() : "cancelling retry deleted the failed export";
  field(cold,"pendingSave",retry.getAbsolutePath());field(cold,"pendingSaveDisposable",true);
  document.invoke(cold,1004,0,null);assert !retry.exists() : "cancelled fresh snapshot was retained";
  Method languageState=MainActivity.class.getDeclaredMethod("languageForState",java.io.File.class);languageState.setAccessible(true);
  java.io.File restoredPack=new java.io.File(root,"ar.tzf"),otherPack=new java.io.File(root,"other.tzf");
  field(cold,"restorePack",restoredPack.getAbsolutePath());field(cold,"restoreLanguage","ar");
  field(cold,"languageLoading",true);
  assert "ar".equals(languageState.invoke(cold,new Object[]{null}));
  assert "ar".equals(languageState.invoke(cold,restoredPack));
  field(cold,"languagePack",restoredPack);
  assert languageState.invoke(cold,otherPack)==null : "old spinner language saved against a new pack";
  java.util.List<String> codes=java.util.Arrays.asList("auto (detect)","en","ar");
  assert MainActivity.languageIndex(codes,"auto")==0;
  assert MainActivity.languageIndex(codes,"AR")==2;
  assert MainActivity.languageIndex(codes,"missing")==1;
  System.out.println("Actual MainActivity Live drain, cold-share deferral, background cleanup, permission deferral, failed-save rendering and Auto restore passed");
 }
}
JAVA
dependencies="$(< "$root/app/build/host-test-classpath.txt")"
javac -cp "$classes:$sdk/platforms/android-36/android.jar:$dependencies" -d "$tmp/classes" "$tmp/dev/tinyasr/app/"*.java
java -ea -cp "$tmp/classes:$classes:$sdk/platforms/android-36/android.jar:$dependencies" dev.tinyasr.app.LiveDrainTest "$tmp"
