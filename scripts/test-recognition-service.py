#!/usr/bin/env python3
"""Exercise the real service with deterministic Android/audio/native stand-ins."""
import pathlib
import struct
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
STUBS = {
    "android/annotation/TargetApi.java": "package android.annotation; public @interface TargetApi {int value();}",
    "android/annotation/SuppressLint.java": "package android.annotation; public @interface SuppressLint {String[] value();}",
    "android/content/Context.java": """package android.content; public class Context {
        public static ComponentCallbacks2 callbacks; public static int registrations;
        public Context createContext(ContextParams p) { return new Context(); }
        public Object getAssets() { return new Object(); }
        public Context getApplicationContext() { return this; }
        public void registerComponentCallbacks(ComponentCallbacks c) { callbacks=(ComponentCallbacks2)c; registrations++; }
    }""",
    "android/content/ComponentCallbacks.java": """package android.content; public interface ComponentCallbacks {
        void onConfigurationChanged(android.content.res.Configuration c); void onLowMemory();
    }""",
    "android/content/ComponentCallbacks2.java": "package android.content; public interface ComponentCallbacks2 extends ComponentCallbacks { void onTrimMemory(int n); }",
    "android/content/res/Configuration.java": "package android.content.res; public class Configuration {}",
    "android/content/ContextParams.java": """package android.content; public class ContextParams {
        public static class Builder { public Builder setNextAttributionSource(Object s) { return this; }
        public ContextParams build() { return new ContextParams(); } }
    }""",
    "android/content/Intent.java": """package android.content; import java.util.*; public class Intent {
        public final Map<String,Object> extras = new HashMap<>();
        public String getStringExtra(String s) { return (String)extras.get(s); }
        public int getIntExtra(String s,int d) { return extras.containsKey(s) ? (int)extras.get(s) : d; }
        public boolean getBooleanExtra(String s, boolean d) { return extras.containsKey(s) ? (boolean)extras.get(s) : d; }
        @SuppressWarnings("unchecked") public ArrayList<String> getStringArrayListExtra(String s) { return (ArrayList<String>)extras.get(s); }
    }""",
    "android/content/AttributionSource.java": "package android.content; public class AttributionSource {}",
    "android/speech/RecognitionSupport.java": """package android.speech; public class RecognitionSupport {
        public java.util.List<String> installed;
        public static class Builder { RecognitionSupport r=new RecognitionSupport();
        public Builder setInstalledOnDeviceLanguages(java.util.List<String> l){r.installed=l;return this;}
        public RecognitionSupport build(){return r;} } }""",
    "android/speech/ModelDownloadListener.java": "package android.speech; public interface ModelDownloadListener { void onSuccess();void onError(int e); }",
    "android/os/Build.java": "package android.os; public class Build { public static class VERSION { public static int SDK_INT=34; } }",
    "android/os/Looper.java": "package android.os; public class Looper { public static Looper getMainLooper() { return new Looper(); } }",
    "android/os/Handler.java": """package android.os; public class Handler {
        public static Runnable delayed; public static long delay; public static int schedules;
        public Handler(Looper l) {} public void removeCallbacks(Runnable r) { if(delayed==r)delayed=null; }
        public void post(Runnable r) { r.run(); }
        public void postDelayed(Runnable r,long ms) { delayed=r; delay=ms; schedules++; }
    }""",
    "android/os/SystemClock.java": "package android.os; public class SystemClock { public static long elapsedRealtime() { return System.nanoTime()/1000000; } }",
    "android/os/RemoteException.java": "package android.os; public class RemoteException extends Exception {}",
    "android/os/Bundle.java": """package android.os; import java.util.*; public class Bundle {
        public final Map<String,Object> values = new HashMap<>();
        public void putString(String k,String v) { values.put(k,v); }
        public void putInt(String k,int v) { values.put(k,v); }
        public void putStringArrayList(String k,ArrayList<String> v) { values.put(k,v); }
    }""",
    "android/text/TextUtils.java": """package android.text; public class TextUtils {
        public static String join(CharSequence d,Iterable<?> v) { StringBuilder b=new StringBuilder();
        for(Object s:v) { if(b.length()>0)b.append(d); b.append(s); } return b.toString(); }
    }""",
    "android/util/Log.java": """package android.util; public class Log {
        public static int i(String t,String m) { return 0; }
        public static int w(String t,String m,Throwable e) { return 0; }
        public static int w(String t,String m) { return 0; }
        public static int e(String t,String m,Throwable e) { return 0; }
    }""",
    "android/speech/RecognizerIntent.java": """package android.speech; public class RecognizerIntent {
        public static final String EXTRA_LANGUAGE="lang", EXTRA_PARTIAL_RESULTS="partial",
        EXTRA_ENABLE_LANGUAGE_SWITCH="switch", EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES="allowed",
        EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES="detect_allowed", EXTRA_ENABLE_LANGUAGE_DETECTION="detect",
        EXTRA_LANGUAGE_SWITCH_INITIAL_ACTIVE_DURATION_TIME_MILLIS="switch_window", EXTRA_LANGUAGE_SWITCH_MAX_SWITCHES="switch_max",
        LANGUAGE_SWITCH_BALANCED="balanced", LANGUAGE_SWITCH_HIGH_PRECISION="high_precision", LANGUAGE_SWITCH_QUICK_RESPONSE="quick_response";
    }""",
    "android/speech/SpeechRecognizer.java": """package android.speech; public class SpeechRecognizer {
        public static final int ERROR_RECOGNIZER_BUSY=8, ERROR_LANGUAGE_UNAVAILABLE=13, ERROR_AUDIO=3,
        ERROR_NO_MATCH=7, ERROR_INSUFFICIENT_PERMISSIONS=9, ERROR_CLIENT=5, ERROR_CANNOT_CHECK_SUPPORT=14,
        LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT=2, LANGUAGE_SWITCH_RESULT_SUCCEEDED=1,
        LANGUAGE_SWITCH_RESULT_NOT_ATTEMPTED=0, LANGUAGE_SWITCH_RESULT_FAILED=2;
        public static final String RESULTS_RECOGNITION="result", DETECTED_LANGUAGE="detected",
        LANGUAGE_DETECTION_CONFIDENCE_LEVEL="confidence", LANGUAGE_SWITCH_RESULT="switch_result";
    }""",
    "android/speech/RecognitionService.java": """package android.speech;
        import android.content.*; import android.os.*;
        public abstract class RecognitionService extends Context {
        public static final int TRIM_MEMORY_RUNNING_LOW=10, TRIM_MEMORY_UI_HIDDEN=20;
        protected abstract void onStartListening(Intent i,Callback c);
        protected abstract void onStopListening(Callback c); protected abstract void onCancel(Callback c);
        public static class SupportCallback { public void onError(int e) {} public void onSupportResult(RecognitionSupport r) {} }
        public void onCheckRecognitionSupport(Intent i,SupportCallback c) {}
        public void onTriggerModelDownload(Intent i,AttributionSource a,ModelDownloadListener l) {}
        public void onCreate() {}
        public void onTrimMemory(int n) { if(Context.callbacks!=null)Context.callbacks.onTrimMemory(n); }
        public void onDestroy() {}
        public static class Callback {
            public Object getCallingAttributionSource() { return new Object(); }
            public void error(int e) throws RemoteException {} public void readyForSpeech(Bundle b) throws RemoteException {}
            public void beginningOfSpeech() throws RemoteException {} public void endOfSpeech() throws RemoteException {}
            public void partialResults(Bundle b) throws RemoteException {} public void results(Bundle b) throws RemoteException {}
            public void languageDetection(Bundle b) {}
        }
    }""",
    "dev/tinyasr/app/ModelStore.java": """package dev.tinyasr.app; import java.io.*; import java.util.*; import android.content.Context;
        public class ModelStore { static File directory;
        public static void log(Context c,String message) {}
        public static List<File> packs(Context c) { File[] f=directory.listFiles((d,n)->n.endsWith(".tzf"));
            Arrays.sort(f,Comparator.comparing(File::getName)); return Arrays.asList(f); }
        public static File vad(Context c) { return new File(directory,"silero_vad.onnx"); }
        public static boolean hasVad(Context c){return vad(c).isFile();}
        public static List<ModelCatalog.Pack> catalog(Context c) {List<ModelCatalog.Pack> p=new ArrayList<>();
            for(File f:packs(c))try{p.add(ModelCatalog.read(f));}catch(IOException e){} return p;}
        public static File languageId(Context c) throws IOException { return new File(directory,"tinylid.bin"); }
    }""",
    "dev/tinyasr/app/Engine.java": """package dev.tinyasr.app; public class Engine {
        public static final int CHUNK_SAMPLES=1600;
        static boolean delayConversion;
        static java.util.concurrent.CountDownLatch conversionEntered,conversionRelease;
        public static float[] pcm16ToFloat(byte[] p,int n) {
        if(delayConversion) { conversionEntered.countDown(); try { assert conversionRelease.await(5,java.util.concurrent.TimeUnit.SECONDS); }
            catch(InterruptedException e) { throw new RuntimeException(e); } }
        float[] f=new float[n/2];
        for(int i=0;i<f.length;i++)f[i]=(short)((p[2*i]&255)|(p[2*i+1]<<8))/32768f; return f; }
    }""",
    "dev/tinyasr/app/NativeWatch.java": """package dev.tinyasr.app; class NativeWatch {
        static java.util.concurrent.Executor io=Runnable::run;
        static boolean safeMode(){return false;} static long begin(String s){return 1;} static void end(long id){} }""",
    "dev/tinyasr/app/MicCapture.java": """package dev.tinyasr.app; import android.content.Context;
        public class MicCapture { static volatile boolean running; static int chunks=20; static boolean stopAfterCapture,lateChunk;
        Thread capture;
        public interface Sink { void onChunk(byte[] p,int n,float l); }
        public interface Failure { void onError(RuntimeException e); }
        public void start(Context c,Sink s, Failure failure) {
            running=true;
            if(lateChunk) { capture=new Thread(()->s.onChunk(new byte[3200],3200,.8f)); capture.start(); return; }
            for(int chunk=0;chunk<chunks;chunk++) { byte[] p=new byte[3200];
            for(int j=0;j<1600;j++) { int i=chunk*1600+j; short v=(short)(i%16000<3200?0:6000*Math.sin(i*.1));
                p[2*j]=(byte)v; p[2*j+1]=(byte)(v>>8); } s.onChunk(p,p.length,.8f); }
            if(stopAfterCapture)TinyAsr.service.onStopListening(TinyAsr.callback); }
        public void stop() { running=false; if(capture!=null) {
            try { capture.join(2000); } catch(InterruptedException e) { Thread.currentThread().interrupt(); }
            capture=null;
        } } }
    """,
    "dev/tinyasr/app/Transcript.java": """package dev.tinyasr.app; public class Transcript {
        public interface Sink { void commit(String s); void partial(String s); }
        public static void dispatch(String s,Sink k) { if(s==null)return;
            if(s.startsWith("final:"))k.commit(s.substring(6)); else k.partial(s); }
    }""",
    "dev/tinyasr/app/TinyAsr.java": """package dev.tinyasr.app; import java.util.*;
        public class TinyAsr {
        static Thread owner; static int loads,lidLoads,lidCalls,processed,stopAt=16000; static long next=1;
        static boolean replaceDuringLoad, failArabic, predictEnglish, cancelOnPush; static volatile boolean blockFinish, blockArabicLoad;
        static int arSessions;
        static java.util.concurrent.CountDownLatch finishEntered,finishRelease,loadEntered,loadRelease;
        static android.speech.RecognitionService.Callback callback;
        static TinyAsrRecognitionService service; static final Map<Long,String> models=new HashMap<>(), sessions=new HashMap<>();
        static final Map<Long,Long> parents=new HashMap<>(); static final Map<String,Integer> samples=new HashMap<>();
        static void thread() { if(owner==null)owner=Thread.currentThread(); assert owner==Thread.currentThread():"native thread changed"; }
        public static int nativePinFast() { thread(); return 2; }
        public static long load(String path,String vad) { thread(); loads++;
            if(blockArabicLoad && path.contains("ar.tzf")) { loadEntered.countDown();
                try { assert loadRelease.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                catch(InterruptedException e) { throw new RuntimeException(e); } }
            if(failArabic && path.contains("ar.tzf"))return 0; long m=next++; models.put(m,path.contains("ar.tzf")?"ar":"en");
            if(replaceDuringLoad) { replaceDuringLoad=false; try { java.nio.file.Files.write(new java.io.File(path).toPath(),new byte[]{0},java.nio.file.StandardOpenOption.APPEND); }
                catch(java.io.IOException e) { throw new RuntimeException(e); } } return m; }
        public static int nativeLangCount(long m) { thread(); return models.get(m).equals("ar")?2:1; }
        public static String nativeLang(long m,int i) { thread(); return models.get(m).equals("ar")?(i==0?"ar":"ar-EG"):"en"; }
        public static void nativeFree(long m) { thread(); assert !parents.containsValue(m):"freed model with a live session"; models.remove(m); }
        public static long nativeLidLoadAsset(Object assets) { thread(); lidLoads++; return 99; }
        public static void nativeLidFree(long m) { thread(); }
        public static String[] nativeLidLanguages(long m) { thread(); return new String[]{"en","ar","other"}; }
        public static float[] nativeLidPredict(long m,float[] pcm,int n,String allowed) { thread(); lidCalls++;
            assert new HashSet<>(Arrays.asList(allowed.split(","))).equals(new HashSet<>(Arrays.asList("en","ar"))):allowed;
            service.onStopListening(callback); return predictEnglish?new float[]{.96f,.02f,.02f}:new float[]{.02f,.96f,.02f}; }
        public static long nativeSessionNew(long m,String start,long lid,int beam) { thread();
            assert lid==0 && !start.contains(","); if(start.startsWith("ar"))arSessions++; long s=next++; sessions.put(s,start); parents.put(s,m); return s; }
        public static String nativeSessionPush(long s,float[] pcm,int n) { thread(); String l=sessions.get(s);
            samples.put(l,samples.getOrDefault(l,0)+n); processed+=n;
            if(cancelOnPush && processed>=19200)service.onCancel(callback);
            if(stopAt>0 && processed>=stopAt)service.onStopListening(callback); return "partial "+l; }
        public static String nativeSessionFinish(long s) { thread();
            if(blockFinish) { finishEntered.countDown(); try { assert finishRelease.await(5,java.util.concurrent.TimeUnit.SECONDS); }
                catch(InterruptedException e) { throw new RuntimeException(e); } }
            return "final:"+sessions.get(s); }
        public static void nativeSessionFree(long s) { thread(); sessions.remove(s); parents.remove(s); }
    }""",
    "dev/tinyasr/app/RecognitionServiceTest.java": """package dev.tinyasr.app;
        import android.content.*; import android.os.*; import android.speech.*; import java.io.*;
        import java.util.*; import java.util.concurrent.*; import java.lang.reflect.*;
        public class RecognitionServiceTest {
        static class Result extends RecognitionService.Callback {
            final CountDownLatch done=new CountDownLatch(1); volatile int error,ready,begins,ends; volatile String text;
            public void readyForSpeech(Bundle p){ready++;}
            public void beginningOfSpeech(){assert ready==1; assert ++begins==1;}
            public void endOfSpeech(){assert !MicCapture.running; assert ++ends==1;}
            public void error(int e) { error=e; done.countDown(); }
            @SuppressWarnings("unchecked") public void results(Bundle b) { text=((List<String>)b.values.get("result")).get(0); done.countDown(); }
        }
        static void barrier(TinyAsrRecognitionService s) throws Exception {
            Field f=TinyAsrRecognitionService.class.getDeclaredField("worker"); f.setAccessible(true);
            ((ExecutorService)f.get(s)).submit(()->{}).get(5,TimeUnit.SECONDS);
        }
        static Result request(TinyAsrRecognitionService s,String language,boolean auto) throws Exception {
            TinyAsr.processed=0; TinyAsr.samples.clear(); TinyAsr.stopAt=auto?0:1600;
            Intent i=new Intent(); i.extras.put("lang",language); i.extras.put("partial",true);
            if(auto) { i.extras.put("switch","balanced"); i.extras.put("allowed",new ArrayList<>(Arrays.asList("en-US","ar-EG"))); }
            Result r=new Result(); TinyAsr.callback=r; s.onStartListening(i,r); assert r.done.await(5,TimeUnit.SECONDS):"request timed out";
            barrier(s); return r;
        }
        public static void main(String[] args) throws Exception {
            ModelStore.directory=new File(args[0]); TinyAsrRecognitionService s=new TinyAsrRecognitionService(); s.onCreate(); TinyAsr.service=s;
            try {
                Intent check=new Intent();check.extras.put("lang","en");
                s.onCheckRecognitionSupport(check,new RecognitionService.SupportCallback(){
                    public void onError(int e){throw new AssertionError(e);}
                    public void onSupportResult(RecognitionSupport r){assert r.installed.containsAll(Arrays.asList("en","ar","ar-EG"));}
                });
                s.onTriggerModelDownload(check,new AttributionSource(),new ModelDownloadListener(){
                    public void onSuccess(){} public void onError(int e){throw new AssertionError(e);}
                });
                Intent precision=new Intent();precision.extras.put("switch","high_precision");
                assert new SpeechOptions(precision).threshold(.60f)==.90f;
                precision.extras.put("switch","quick_response");assert new SpeechOptions(precision).threshold(.85f)==.60f;
                ArrayList<Object> oversized=new ArrayList<>(Collections.nCopies(32,123)); oversized.add("en");
                precision.extras.put("allowed",oversized);assert new SpeechOptions(precision).switchLanguages.isEmpty();
                Result en=request(s,"en-US",false); assert en.error==0 && en.text.equals("en");
                assert en.ready==1 && en.begins==1 && en.ends==1 : "speech callbacks did not bracket capture";
                Runnable expiry=Handler.delayed; assert expiry!=null;
                Intent rejectedOptions=new Intent(); rejectedOptions.extras.put("switch","unsupported-mode");
                Result rejected=new Result(); s.onStartListening(rejectedOptions,rejected);
                assert rejected.error==SpeechRecognizer.ERROR_CLIENT && Handler.delayed==expiry : "rejected request cancelled cache expiry";
                assert TinyAsr.samples.get("en")==32000:"stop lost queued audio";
                assert TinyAsr.loads==1 && TinyAsr.lidLoads==0;
                assert request(s,"en-GB",false).text.equals("en"); assert TinyAsr.loads==1:"warm pack reloaded";
                assert request(s,"ar-EG",false).text.equals("ar-EG"); assert TinyAsr.loads==2;
                assert request(s,"fr-FR",false).error==13;
                Build.VERSION.SDK_INT=23;
                assert request(s,"fr-FR",false).error==5;
                Build.VERSION.SDK_INT=34;
                Result auto=request(s,"en-US",true);
                assert auto.error==0 && auto.text.equals("ar-EG");
                assert TinyAsr.lidLoads==1 && TinyAsr.lidCalls==1;
                assert TinyAsr.samples.get("ar-EG")==32000:"language switch lost or duplicated audio";
                request(s,"en-US",true); assert TinyAsr.lidLoads==1:"warm detector reloaded";
                MicCapture.stopAfterCapture=true;
                assert request(s,"en-US",true).text.equals("ar-EG"):"Stop skipped queued language detection";
                MicCapture.chunks=11;
                assert request(s,"en-US",true).text.equals("ar-EG"):"Stop missed trailing detection window";
                assert TinyAsr.samples.get("ar-EG")==17600;
                MicCapture.chunks=20;
                MicCapture.stopAfterCapture=false;
                TinyAsr.predictEnglish=true;
                assert request(s,"ar-EG",true).text.equals("en"):"Arabic primary could not switch to English";
                assert TinyAsr.samples.get("en")==32000;
                TinyAsr.predictEnglish=false;
                TinyAsr.failArabic=true;
                assert request(s,"en-US",true).text.equals("en"):"optional switch failure lost dictation";
                TinyAsr.failArabic=false;

                int detections=TinyAsr.lidCalls;
                Intent detectionOnly=new Intent(); detectionOnly.extras.put("lang","en-US");
                detectionOnly.extras.put("detect",true);
                detectionOnly.extras.put("detect_allowed",new ArrayList<>(Arrays.asList("en","ar")));
                Result detectionResult=new Result(); TinyAsr.callback=detectionResult;
                TinyAsr.stopAt=1600; TinyAsr.processed=0; s.onStartListening(detectionOnly,detectionResult);
                assert detectionResult.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert detectionResult.text.equals("en") && TinyAsr.lidCalls==detections+1:"detection list authorized a switch";
                detections=TinyAsr.lidCalls;
                detectionOnly.extras.remove("detect_allowed"); detectionOnly.extras.put("switch","balanced");
                detectionOnly.extras.put("allowed",new ArrayList<>(Arrays.asList(123,null,"")));
                Result malformed=new Result(); TinyAsr.callback=malformed; s.onStartListening(detectionOnly,malformed);
                assert malformed.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert malformed.text.equals("en") && TinyAsr.lidCalls==detections:"invalid allow-list was accepted";

                Intent disabledSwitch = new Intent(); disabledSwitch.extras.put("lang","en");
                disabledSwitch.extras.put("switch","balanced"); disabledSwitch.extras.put("switch_max",0);
                Result fixed = new Result(); TinyAsr.callback=fixed; s.onStartListening(disabledSwitch,fixed);
                assert fixed.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert fixed.text.equals("en") : "zero switch budget was ignored";

                Intent followIntent=new Intent(); followIntent.extras.put("lang","ar-EG");
                Result follow=new Result();
                Result terminalRestart=new Result() { public void results(Bundle b) {
                    super.results(b); TinyAsr.callback=follow; s.onStartListening(followIntent,follow);
                } };
                Intent firstIntent=new Intent(); firstIntent.extras.put("lang","en-US");
                TinyAsr.processed=0; TinyAsr.stopAt=1600; TinyAsr.callback=terminalRestart;
                s.onStartListening(firstIntent,terminalRestart);
                assert follow.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert follow.error==0 && follow.text.equals("ar-EG"):"terminal callback restart was rejected";

                TinyAsr.finishEntered=new CountDownLatch(1); TinyAsr.finishRelease=new CountDownLatch(1);
                TinyAsr.blockFinish=true; TinyAsr.stopAt=1600; TinyAsr.processed=0;
                Intent restart=new Intent(); restart.extras.put("lang","en-US");
                Result canceled=new Result(); TinyAsr.callback=canceled; s.onStartListening(restart,canceled);
                assert TinyAsr.finishEntered.await(5,TimeUnit.SECONDS);
                s.onCancel(canceled);
                Result next=new Result(); TinyAsr.callback=next; s.onStartListening(restart,next);
                TinyAsr.blockFinish=false; TinyAsr.finishRelease.countDown();
                assert next.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert next.error==0 && next.text.equals("en"):"immediate restart was rejected";
                assert canceled.done.getCount()==1:"canceled finish delivered a result";

                int arabicSessions=TinyAsr.arSessions;
                TinyAsr.loadEntered=new CountDownLatch(1); TinyAsr.loadRelease=new CountDownLatch(1);
                TinyAsr.blockArabicLoad=true; TinyAsr.stopAt=0; TinyAsr.processed=0;
                Intent switching=new Intent(); switching.extras.put("lang","en-US");
                switching.extras.put("switch","balanced");
                switching.extras.put("allowed",new ArrayList<>(Arrays.asList("en-US","ar-EG")));
                Result cancelLoad=new Result(); TinyAsr.callback=cancelLoad; s.onStartListening(switching,cancelLoad);
                assert TinyAsr.loadEntered.await(5,TimeUnit.SECONDS);
                s.onCancel(cancelLoad);
                Result afterLoad=new Result(); TinyAsr.callback=afterLoad; TinyAsr.stopAt=1600;
                s.onStartListening(restart,afterLoad);
                TinyAsr.blockArabicLoad=false; TinyAsr.loadRelease.countDown();
                assert afterLoad.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert afterLoad.error==0 && afterLoad.text.equals("en");
                assert cancelLoad.done.getCount()==1 && TinyAsr.arSessions==arabicSessions:"canceled switch started replay";

                int beforeCancelLid=TinyAsr.lidCalls;
                MicCapture.chunks=12; MicCapture.stopAfterCapture=true;
                TinyAsr.cancelOnPush=true; TinyAsr.processed=0; TinyAsr.stopAt=0;
                Result cancelPush=new Result(); TinyAsr.callback=cancelPush; s.onStartListening(switching,cancelPush);
                barrier(s);
                assert cancelPush.done.getCount()==1 && TinyAsr.lidCalls==beforeCancelLid:"Cancel ran a Stop-only final probe";
                TinyAsr.cancelOnPush=false; MicCapture.chunks=20; MicCapture.stopAfterCapture=false;

                Engine.conversionEntered=new CountDownLatch(1); Engine.conversionRelease=new CountDownLatch(1);
                Engine.delayConversion=true; MicCapture.lateChunk=true;
                TinyAsr.processed=0; TinyAsr.samples.clear(); TinyAsr.stopAt=1600;
                Result late=new Result(); TinyAsr.callback=late; s.onStartListening(restart,late);
                assert Engine.conversionEntered.await(5,TimeUnit.SECONDS);
                Thread.sleep(30); s.onStopListening(late); Thread.sleep(150); Engine.conversionRelease.countDown();
                assert late.done.await(5,TimeUnit.SECONDS); barrier(s);
                assert TinyAsr.samples.get("en")==1600:"Stop lost an in-flight microphone callback";
                assert late.error==0;
                Engine.delayConversion=false; MicCapture.lateChunk=false;

                MicCapture.chunks=65;
                assert request(s,"en-US",false).error==3:"queue overflow was silent";
                MicCapture.chunks=20;
                s.onTrimMemory(20); barrier(s); assert !TinyAsr.models.isEmpty():"UI hide evicted warm model";
                s.onTrimMemory(15); barrier(s); assert TinyAsr.models.isEmpty();
                TinyAsr.replaceDuringLoad=true;
                assert request(s,"en-US",false).error==5:"concurrent replacement was cached";
                assert TinyAsr.models.isEmpty();
                assert request(s,"en-US",false).text.equals("en");
                assert TinyAsr.sessions.isEmpty();
                int loadsBeforeRebind=TinyAsr.loads;
                int schedules=Handler.schedules; Runnable deadline=Handler.delayed;
                s.onDestroy();
                TinyAsrRecognitionService idleProbe=new TinyAsrRecognitionService(); idleProbe.onCreate(); idleProbe.onDestroy();
                assert Handler.schedules==schedules && Handler.delayed==deadline:"idle bind/unbind extended cache lifetime";
                TinyAsrRecognitionService rebound=new TinyAsrRecognitionService(); rebound.onCreate(); TinyAsr.service=rebound;
                assert request(rebound,"en-US",false).text.equals("en");
                assert TinyAsr.loads==loadsBeforeRebind:"service rebind lost warm weights";
                assert Context.registrations==1:"duplicate application memory callbacks";
                for(Field field:Context.callbacks.getClass().getDeclaredFields()) {
                    assert !Context.class.isAssignableFrom(field.getType()):"cached callback retained a Context";
                }
                rebound.onDestroy();
                assert !TinyAsr.models.isEmpty():"service destroy evicted process cache";
                Runnable idle=Handler.delayed; assert idle!=null && Handler.delay==120000;
                Handler.delayed=null; idle.run(); barrier(rebound); assert TinyAsr.models.isEmpty();
                TinyAsrRecognitionService pressure=new TinyAsrRecognitionService(); pressure.onCreate(); TinyAsr.service=pressure;
                assert request(pressure,"en-US",false).text.equals("en"); pressure.onDestroy();
                Context.callbacks.onLowMemory(); barrier(pressure); assert TinyAsr.models.isEmpty();
                System.out.println("Service routing, cache/rebind, owner, replay, cancellation, drain and trim checks passed");
            } finally { s.onDestroy(); barrierShutdown(s); }
        }
        static void barrierShutdown(TinyAsrRecognitionService s) throws Exception {
            Field f=TinyAsrRecognitionService.class.getDeclaredField("worker");f.setAccessible(true);
            ExecutorService executor=(ExecutorService)f.get(null);
            try {
                Method release=TinyAsrRecognitionService.class.getDeclaredMethod("releaseModels"); release.setAccessible(true);
                executor.submit(()->{try {release.invoke(null);}catch(Exception e){throw new RuntimeException(e);}}).get(5,TimeUnit.SECONDS);
            } finally { executor.shutdown(); }
            assert executor.awaitTermination(5,TimeUnit.SECONDS);
            assert TinyAsr.models.isEmpty() && TinyAsr.sessions.isEmpty();
        }
    }""",
}

def header(*languages):
    def text(s):
        b = s.encode()
        return struct.pack('<H', len(b)) + b
    return (b'TZF7' + struct.pack('<I', 1) + text('n_langs') + struct.pack('<iI', len(languages), len(languages))
            + b''.join(text(f'lang.{i}') + text(lang) for i, lang in enumerate(languages)))

with tempfile.TemporaryDirectory(prefix='tinyasr-service-') as tmp:
    tmp = pathlib.Path(tmp)
    files = []
    for name, source in STUBS.items():
        p = tmp / name
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(source)
        files.append(str(p))
    for name in ('TinyAsrRecognitionService', 'ModelCatalog', 'LanguageProbe', 'SpeechOptions'):
        files.append(str(ROOT / f'app/src/main/java/dev/tinyasr/app/{name}.java'))
    (tmp / 'ar.tzf').write_bytes(header('ar', 'ar-EG'))
    (tmp / 'en.tzf').write_bytes(header('en'))
    (tmp / 'silero_vad.onnx').write_bytes(b'vad')
    (tmp / 'tinylid.bin').write_bytes(b'lid')
    subprocess.run(['javac', '-d', str(tmp / 'classes'), *files], check=True)
    subprocess.run(['java', '-ea', '-cp', str(tmp / 'classes'), 'dev.tinyasr.app.RecognitionServiceTest', str(tmp)], check=True)
