package dev.tinyasr.app;

import android.content.Context;
import android.net.Uri;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class StorageTest {
    static void string(DataOutputStream out, String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        out.writeShort(Short.reverseBytes((short) b.length)); out.write(b);
    }
    static byte[] header() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeBytes("TZF7"); out.writeInt(Integer.reverseBytes(1));
        string(out, "n_langs"); out.writeInt(Integer.reverseBytes(1));
        out.writeInt(Integer.reverseBytes(1)); string(out,"lang.0"); string(out,"en");
        return bytes.toByteArray();
    }
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]), assets = new File(dir,"assets");
        File models = new File(assets,"models"); models.mkdirs();
        Context context = new Context(new File(dir,"private"), assets);
        File source = new File(dir,"model.tzf"); Files.write(source.toPath(),header());
        File installed = ModelStore.importUri(context,new Uri(source));
        byte[] old = Files.readAllBytes(installed.toPath());
        // Metadata passes, native validation rejects: never publish over the working model.
        TinyAsr.valid = false;
        try { ModelStore.importUri(context,new Uri(source)); throw new AssertionError("invalid model published"); }
        catch(IOException expected) { }
        assert Arrays.equals(old,Files.readAllBytes(installed.toPath()));
        assert Arrays.stream(ModelStore.dir(context).listFiles()).noneMatch(f->f.getName().endsWith(".part"));
        TinyAsr.valid = true;
        // Full startup must not replace an imported model of a different size.
        Files.write(new File(models,"model.tzf").toPath(),new byte[200]);
        ModelStore.installBundled(context);
        assert Arrays.equals(old,Files.readAllBytes(installed.toPath()));
        // A failed rename preserves the existing destination.
        var publish = ModelStore.class.getDeclaredMethod("publish",File.class,File.class); publish.setAccessible(true);
        try { publish.invoke(null,new File(dir,"missing.part"),installed); throw new AssertionError("rename succeeded"); }
        catch(java.lang.reflect.InvocationTargetException expected) { assert expected.getCause() instanceof IOException; }
        assert Arrays.equals(old,Files.readAllBytes(installed.toPath()));
        File vad = new File(dir,"SILERO_VAD.ONNX"); Files.write(vad.toPath(),new byte[8]);
        assert ModelStore.importUri(context,new Uri(vad)).getName().equals(ModelStore.VAD);
        String unicode = "x".repeat(8191) + "أحمد";
        Files.writeString(new File(context.getFilesDir(),"tinyasr.log").toPath(),unicode);
        assert ModelStore.readLog(context).equals(unicode);
        File one = ShareFiles.newTranscript(context,"one"), two = ShareFiles.newTranscript(context,"two");
        assert !one.equals(two) && Files.readString(one.toPath()).equals("one");
        java.util.concurrent.CountDownLatch held=new java.util.concurrent.CountDownLatch(1), release=new java.util.concurrent.CountDownLatch(1);
        ShareFiles.exports.execute(()->{held.countDown();try{release.await();}catch(InterruptedException e){throw new AssertionError(e);}});
        assert held.await(5,java.util.concurrent.TimeUnit.SECONDS);
        File snapshot=ShareFiles.newSnapshot(context,"one"), destination=new File(dir,"accepted-export.txt");
        String[] outcome={"not completed"}; java.util.concurrent.CountDownLatch saved=new java.util.concurrent.CountDownLatch(1);
        ShareFiles.exportSnapshot(context,snapshot,new Uri(destination),error->{outcome[0]=error;saved.countDown();});
        assert !destination.exists() && ShareFiles.pendingSnapshots(context).length==0;
        NativeWatch.io.submit(()->{}).get(1,java.util.concurrent.TimeUnit.SECONDS); // Metadata is not behind held export I/O.
        java.util.concurrent.ExecutorService activityIo=java.util.concurrent.Executors.newSingleThreadExecutor();
        activityIo.shutdownNow();
        release.countDown(); assert saved.await(5,java.util.concurrent.TimeUnit.SECONDS);
        assert outcome[0]==null && Files.readString(destination.toPath()).equals("one") && !snapshot.exists();
        File failed=ShareFiles.newSnapshot(context,"recover this"); java.util.concurrent.CountDownLatch failedSave=new java.util.concurrent.CountDownLatch(1);
        ShareFiles.exportSnapshot(context,failed,new Uri(new File(dir,"missing-dir/out")),error->{outcome[0]=error;failedSave.countDown();});
        assert failedSave.await(5,java.util.concurrent.TimeUnit.SECONDS);
        assert outcome[0]!=null && failed.exists() && ShareFiles.pendingSnapshots(context).length==1;
        assert ShareFiles.discardSnapshot(context,failed) && !failed.exists();
        assert !ShareFiles.discardSnapshot(context,source) && source.exists();
        one.setLastModified(1); ShareFiles.newTranscript(context,"new share");
        assert !one.exists() && two.exists() : "expired share cleanup removed a recent file or kept an old copy";
        File sharedAudio = ShareFiles.newRecording(context, source);
        Files.delete(source.toPath());
        assert Arrays.equals(old, Files.readAllBytes(sharedAudio.toPath())) : "shared audio depended on the retry source";
        // Generated input tests the real copy ceiling with constant heap usage.
        File big = new File(dir,"oversized.part");
        try {
            ModelStore.copyBounded(new InputStream() {
                long left = 256L * 1024 * 1024 + 1;
                public int read(){return left-- > 0 ? 0 : -1;}
                public int read(byte[] b,int off,int n){if(left==0)return -1;int count=(int)Math.min(left,n);left-=count;return count;}
            },big);
            throw new AssertionError("model copy has no limit");
        } catch(IOException expected) { assert expected.getMessage().contains("256 MiB"); }
        finally { Files.deleteIfExists(big.toPath()); }
        java.util.concurrent.CountDownLatch mutationHeld=new java.util.concurrent.CountDownLatch(1), mutationRelease=new java.util.concurrent.CountDownLatch(1);
        java.util.List<String> order=java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        int notifications=Prefs.changes.get();
        File queuedSource=new File(dir,"queued.tzf");Files.write(queuedSource.toPath(),header());
        java.util.concurrent.atomic.AtomicReference<Exception> importFailure=new java.util.concurrent.atomic.AtomicReference<>();
        ModelStore.submit(context,()->{mutationHeld.countDown();try{mutationRelease.await();ModelStore.importUri(context,new Uri(queuedSource));}
            catch(Exception e){importFailure.set(e);}order.add("import");});
        assert mutationHeld.await(5,java.util.concurrent.TimeUnit.SECONDS);
        ModelStore.submit(context,()->{ModelStore.clear(context);order.add("remove");});
        assert ModelStore.isBusy() && order.isEmpty() && Prefs.changes.get()==notifications+2;
        mutationRelease.countDown();
        // Shared-host fsync latency is not a correctness deadline; ordering/notification assertions still apply.
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while((ModelStore.isBusy()||Prefs.changes.get()<notifications+4)&&System.nanoTime()<deadline)Thread.sleep(5);
        assert Prefs.changes.get()==notifications+4;
        assert !ModelStore.isBusy() && importFailure.get()==null && order.equals(java.util.Arrays.asList("import","remove"));
        assert !new File(ModelStore.dir(context),"queued.tzf").exists() : "late import resurrected removed model";
        System.out.println("Atomic model storage/serialized mutations, isolated export I/O, snapshot retry/cleanup and share expiry passed");
    }
}
