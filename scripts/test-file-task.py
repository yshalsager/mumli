#!/usr/bin/env python3
"""Exercise the real retained file owner with deterministic Android/native stand-ins."""
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SOURCES = {
    "android/content/Context.java": """package android.content;
        public class Context {
            public Context getApplicationContext(){return this;}
            public java.io.File getFilesDir(){return new java.io.File(System.getProperty("test.root"),"files");}
            public java.io.File getCacheDir(){return new java.io.File(System.getProperty("test.root"),"cache");}
            public ContentResolver getContentResolver(){return ContentResolver.instance;}
            public String getString(int id,Object...args){return id+" "+java.util.Arrays.toString(args);}
        }""",
    "android/app/Application.java": "package android.app; public class Application extends android.content.Context {}",
    "android/content/ContentResolver.java": """package android.content;
        public class ContentResolver { public static final ContentResolver instance=new ContentResolver();
            public java.io.InputStream input;
            public java.io.InputStream openInputStream(android.net.Uri uri){return input;}
        }""",
    "android/net/Uri.java": "package android.net; public class Uri {}",
    "android/os/Looper.java": "package android.os; public class Looper {public static Looper getMainLooper(){return new Looper();}}",
    "android/os/Handler.java": """package android.os; public class Handler {
        public static final java.util.concurrent.BlockingQueue<Runnable> queue=new java.util.concurrent.LinkedBlockingQueue<>();
        public Handler(Looper looper){} public boolean post(Runnable work){queue.add(work);return true;}
    }""",
    "androidx/lifecycle/AndroidViewModel.java": """package androidx.lifecycle;
        public class AndroidViewModel {public AndroidViewModel(android.app.Application app){} protected void onCleared(){}}
    """,
    "dev/tinyasr/app/R.java": """package dev.tinyasr.app; public class R {public static class string {
        public static final int meta_file=1,copying_audio=2,waiting_for_models=3,loading_pack=4,
            decoding_audio=5,file_progress=6,preparing_recognition=7,transcribing=8,capture_stopping=9;
    }}""",
    "dev/tinyasr/app/Prefs.java": """package dev.tinyasr.app; class Prefs {
        static boolean saveOk=true; static String text;
        Prefs(android.content.Context app){} void setChoice(java.io.File pack,String wanted){}
        boolean saveResult(String value,String meta){text=value;return saveOk;} void clearCrashState(){}
    }""",
    "dev/tinyasr/app/WavRecorder.java": "package dev.tinyasr.app; class WavRecorder {static void recover(java.io.File f){}}",
    "dev/tinyasr/app/RecordingService.java": "package dev.tinyasr.app; class RecordingService {static java.io.File dir(android.content.Context c){return new java.io.File(c.getFilesDir(), \"recordings\");}}",
    "dev/tinyasr/app/ModelStore.java": """package dev.tinyasr.app; class ModelStore {
        static void log(android.content.Context app,String message){}
        static void copyBounded(java.io.InputStream in,java.io.File file)throws java.io.IOException {
            try(java.io.OutputStream out=new java.io.FileOutputStream(file)) {
                byte[] b=new byte[64];int n;while((n=in.read(b))!=-1)out.write(b,0,n);
            }
        }
    }""",
    "dev/tinyasr/app/Engine.java": """package dev.tinyasr.app; class Engine {
        static final Engine instance=new Engine(); static Engine get(){return instance;} long lid(android.content.Context c){return 0;}
        final java.util.concurrent.ExecutorService owner=java.util.concurrent.Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r);t.setDaemon(true);return t;});
        interface Job {void run(Engine engine)throws Exception;} interface Callback {void done(String error);}
        void submit(String path,Transcriber.Cancellation cancel,Job work,Callback callback) {
            owner.execute(()->{String error=null;try{cancel.check();work.run(this);}
                catch(Throwable t){error=t.getMessage();}callback.done(error);});
        }
        long models(){return 42;} String[] langs(){return new String[]{"en","ar"};}
    }""",
    "dev/tinyasr/app/Transcriber.java": """package dev.tinyasr.app; class Transcriber {
        static class Cancellation {volatile boolean cancelled;void check()throws java.io.IOException{if(cancelled)throw new java.io.IOException("cancelled");}}
        interface Progress {void update(boolean decoding,int percent);}
        static class Result {final String text,detectedLang="en";final long decodeMs=1,runMs=2;Result(String text){this.text=text;}}
        static class Gates {
            final java.util.concurrent.CountDownLatch entered=new java.util.concurrent.CountDownLatch(1), advance=new java.util.concurrent.CountDownLatch(1), finish=new java.util.concurrent.CountDownLatch(1);
        }
        static volatile Gates gates; static int calls; static String output="new transcript";
        static Result transcribe(long models,long lid,java.io.File audio,String lang,Cancellation cancel,Progress progress)throws Exception {
            Gates held=gates;String text=output;calls++;cancel.check();progress.update(true,17);progress.update(false,41);held.entered.countDown();
            if(!held.advance.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("advance timed out");
            progress.update(false,63);
            if(!held.finish.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("finish timed out");
            cancel.check();progress.update(false,100);return new Result(text);
        }
    }""",
}

with tempfile.TemporaryDirectory() as directory:
    tmp = Path(directory)
    files = []
    for name, source in SOURCES.items():
        path = tmp / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source)
        files.append(str(path))
    for name in ("files/recordings", "cache"):
        (tmp / name).mkdir(parents=True)
    subprocess.run(["javac", "-d", str(tmp / "classes"), *files,
                    str(ROOT / "app/src/main/java/dev/tinyasr/app/FileTask.java"),
                    str(ROOT / "app/src/main/java/dev/tinyasr/app/ModelCatalog.java"),
                    str(ROOT / "tests/FileTaskTest.java")], check=True)
    subprocess.run(["java", "-ea", f"-Dtest.root={tmp}", "-cp", str(tmp / "classes"),
                    "dev.tinyasr.app.FileTaskTest"], check=True)
