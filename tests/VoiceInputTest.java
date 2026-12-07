package dev.tinyasr.app;

import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.Button;
import android.widget.TextView;
import java.lang.reflect.*;
import java.util.Arrays;

/** Actual IME callbacks/edit handlers; only Android UI and speech transport are replaced on the host. */
public final class VoiceInputTest {
    static sun.misc.Unsafe unsafe;
    static void field(Object target, String name, Object value) throws Exception {
        Field f = target.getClass() == Harness.class ? VoiceInputService.class.getDeclaredField(name) : target.getClass().getDeclaredField(name);
        f.setAccessible(true); f.set(target, value);
    }
    static int counter(Object target, String name) throws Exception { return target.getClass().getField(name).getInt(target); }
    static final class Editor implements InvocationHandler {
        final StringBuilder text = new StringBuilder("word");
        int cursor = 4, selection = 4, commits, action = -1, reads;
        boolean accept = true, acceptAction = true;
        final InputConnection connection = (InputConnection) Proxy.newProxyInstance(VoiceInputTest.class.getClassLoader(),
                new Class<?>[]{InputConnection.class}, this);
        public Object invoke(Object proxy, Method method, Object[] args) {
            switch (method.getName()) {
                case "getSelectedText": reads++; return text.substring(Math.min(selection,cursor),Math.max(selection,cursor));
                case "getTextBeforeCursor": reads++; return text.substring(Math.max(0,cursor-(int)args[0]),cursor);
                case "commitText":
                    commits++; if (!accept) return false;
                    int start = Math.min(selection,cursor); String value = args[0].toString();
                    text.replace(start,Math.max(selection,cursor),value); cursor = selection = start+value.length(); return true;
                case "performEditorAction": action=(int)args[0]; return acceptAction;
                default: return method.getReturnType()==boolean.class ? Boolean.TRUE : null;
            }
        }
        void set(String value) { text.setLength(0); text.append(value); cursor=selection=text.length(); }
    }
    public static final class Harness extends VoiceInputService {
        InputConnection connection; EditorInfo info; Object clipboard; boolean shown = true; int switches, rawDeletes;
        @Override public InputConnection getCurrentInputConnection() { return connection; }
        @Override public EditorInfo getCurrentInputEditorInfo() { return info; }
        @Override public boolean isInputViewShown() { return shown; }
        @Override public Object getSystemService(String name) { return clipboard; }
        @Override public CharSequence getTextForImeAction(int action) { return "Action " + action; }
        @Override public void sendDownUpKeyEvents(int key) { assert key==android.view.KeyEvent.KEYCODE_DEL; rawDeletes++; }
        @Override void switchKeyboard() { switches++; }
    }
    static Harness service(Editor editor) throws Exception {
        Harness h = (Harness) unsafe.allocateInstance(Harness.class);
        h.connection=editor.connection; h.info=new EditorInfo(); h.info.inputType=InputType.TYPE_CLASS_TEXT;
        h.shown=true; h.clipboard=unsafe.allocateInstance(android.content.ClipboardManager.class);
        for (String name : new String[]{"start","cancel","copy","backspace","space","enter","more","setup"}) field(h,name,new Button(null));
        field(h,"status",new TextView(null)); field(h,"preview",new TextView(null));
        field(h,"language",unsafe.allocateInstance(Dropdown.class)); return h;
    }
    static TextView widget(Harness h, String name) throws Exception {
        Field f=VoiceInputService.class.getDeclaredField(name); f.setAccessible(true); return (TextView)f.get(h);
    }
    static RecognitionListener request(Harness h) throws Exception {
        field(h,"active",new VoiceInputService.Binding(h.connection,0));
        field(h,"recognizer",unsafe.allocateInstance(SpeechRecognizer.class));
        return h.listener((VoiceInputService.Binding) get(h,"active"));
    }
    static Object get(Harness h, String name) throws Exception {
        Field f=VoiceInputService.class.getDeclaredField(name);f.setAccessible(true);return f.get(h);
    }
    static Bundle result(String text) {
        Bundle b=new Bundle();b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION,new java.util.ArrayList<>(Arrays.asList(text)));return b;
    }
    public static void main(String[] args) throws Exception {
        Field access=sun.misc.Unsafe.class.getDeclaredField("theUnsafe");access.setAccessible(true);unsafe=(sun.misc.Unsafe)access.get(null);
        Editor editor=new Editor(); Harness h=service(editor);
        for (String text : new String[]{"مُ", "😀", "👍🏽", "🇪🇬", "👨‍👩‍👧‍👦", "selected text"}) {
            editor.set(text); editor.selection=0;
            int keys=h.rawDeletes, reads=editor.reads, commits=editor.commits;
            h.edit(R.id.imeBackspace);
            assert h.rawDeletes==keys+1 && editor.reads==reads && editor.commits==commits : "Backspace did not delegate to editor";
        }
        editor.set("word");
        h.edit(R.id.imeSpace); assert editor.text.toString().equals("word ");
        h.edit(R.id.imeEnter); assert editor.text.toString().equals("word \n") && editor.action==-1;
        for (int action : new int[]{EditorInfo.IME_ACTION_GO,EditorInfo.IME_ACTION_SEARCH,EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_NEXT,EditorInfo.IME_ACTION_DONE,EditorInfo.IME_ACTION_PREVIOUS}) {
            h.info.imeOptions=action; int commits=editor.commits; h.edit(R.id.imeEnter);
            assert editor.action==action && editor.commits==commits : "action sent newline";
        }
        h.info.actionLabel="Continue";h.info.actionId=91;h.edit(R.id.imeEnter);assert editor.action==91;
        h.info.imeOptions=EditorInfo.IME_ACTION_SEND|EditorInfo.IME_FLAG_NO_ENTER_ACTION;
        int commits=editor.commits;editor.action=-1;h.edit(R.id.imeEnter);
        assert editor.action==-1 && editor.commits==commits+1 : "ignored no-enter-action";
        h.info.actionLabel=null;h.info.imeOptions=EditorInfo.IME_ACTION_SEND;editor.acceptAction=false;
        commits=editor.commits;h.edit(R.id.imeEnter);assert editor.commits==commits : "failed Send fell back to newline";
        assert widget(h,"status").getText().toString().equals(h.getString(R.string.voice_edit_failed));
        field(h,"sensitive",true);int reads=editor.reads, deletes=h.rawDeletes;h.edit(R.id.imeBackspace);
        assert h.rawDeletes==deletes+1 && editor.reads==reads : "password deletion read password content";
        field(h,"sensitive",false);h.shown=false;commits=editor.commits;h.edit(R.id.imeSpace);assert editor.commits==commits;
        h.shown=true;h.info.inputType=InputType.TYPE_NULL;h.edit(R.id.imeSpace);assert editor.commits==commits;
        h.info.inputType=InputType.TYPE_CLASS_TEXT;h.info.imeOptions=EditorInfo.IME_ACTION_SEND;editor.action=-1;
        RecognitionListener listener=request(h);SpeechRecognizer recognizer=(SpeechRecognizer)get(h,"recognizer");
        listener.onReadyForSpeech(new Bundle());
        assert !widget(h,"backspace").isEnabled() && !widget(h,"space").isEnabled() && !widget(h,"enter").isEnabled();
        h.edit(R.id.imeSpace);assert editor.commits==commits : "edited during dictation";
        h.requestKeyboard();assert h.switches==0 && counter(recognizer,"stops")==1;
        listener.onResults(result("hello"));listener.onResults(result("hello"));
        assert h.switches==1 && editor.commits==commits+1 : "switch happened before or duplicated insertion";
        assert editor.action==-1 : "recognition completion auto-sent the field";
        assert widget(h,"copy").getVisibility()==View.GONE && widget(h,"backspace").isEnabled();
        h=service(editor);listener=request(h);recognizer=(SpeechRecognizer)get(h,"recognizer");
        h.requestKeyboard(); assert h.switches==0 && counter(recognizer,"stops")==0;
        listener.onReadyForSpeech(new Bundle());assert counter(recognizer,"stops")==1 : "preparing switch never stopped";
        editor.accept=false;listener.onResults(result("retained"));
        assert h.switches==0 && widget(h,"preview").getText().toString().equals("retained");
        assert widget(h,"copy").getVisibility()==View.VISIBLE && widget(h,"copy").isEnabled() : "rejected text lost Copy";
        assert widget(h,"cancel").isEnabled() && !widget(h,"enter").isEnabled() : "failed text has no safe discard path";
        h.requestKeyboard();assert h.switches==0 && widget(h,"preview").length()>0 : "second switch discarded failed insert";
        field(h.clipboard,"fail",true);h.copyPreview();
        assert widget(h,"preview").getText().toString().equals("retained") && widget(h,"copy").isEnabled() : "copy failure lost text";
        field(h.clipboard,"fail",false);h.copyPreview();
        assert widget(h,"preview").length()==0 && widget(h,"copy").getVisibility()==View.GONE;
        Object clip=h.clipboard.getClass().getField("clip").get(h.clipboard);
        Object description=clip.getClass().getField("description").get(clip);
        Object extras=description.getClass().getField("extras").get(description);
        assert extras.getClass().getField("sensitive").getBoolean(extras) : "copied dictation not marked sensitive";
        h.requestKeyboard();assert h.switches==1 : "copy did not unblock keyboard";
        h=service(editor);listener=request(h);listener.onResults(result("discard me"));
        Method abort=VoiceInputService.class.getDeclaredMethod("abort");abort.setAccessible(true);abort.invoke(h);
        h.requestKeyboard();assert h.switches==1 : "discard did not unblock keyboard";
        h=service(editor);listener=request(h);h.requestKeyboard();
        field(h,"editorEpoch",1L);listener.onResults(result("stale"));assert h.switches==0;
        h=service(editor);listener=request(h);h.requestKeyboard();
        listener.onError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE);
        assert h.switches==0 && widget(h,"setup").getVisibility()==View.VISIBLE;
        h=service(editor);listener=request(h);listener.onError(SpeechRecognizer.ERROR_CLIENT);
        assert widget(h,"setup").getVisibility()==View.VISIBLE : "API23-30 missing-pack recovery hidden";
        h=service(editor);listener=request(h);listener.onReadyForSpeech(new Bundle());recognizer=(SpeechRecognizer)get(h,"recognizer");
        field(recognizer,"failStop",true);h.requestKeyboard();assert h.switches==0 && get(h,"active")==null;
        h=service(editor);h.requestKeyboard();assert h.switches==1 : "idle keyboard switch blocked";
        for (int error : new int[]{SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT}) {
            h=service(editor);listener=request(h);listener.onReadyForSpeech(new Bundle());h.requestKeyboard();
            commits=editor.commits;listener.onError(error);listener.onError(error);
            assert h.switches==1 && editor.commits==commits : "no-speech outcome lost or duplicated keyboard switch";
            h=service(editor);listener=request(h);listener.onError(error);
            assert h.switches==0 : "no-speech switched without a user request";
        }
        for (String empty : new String[]{null, "", "  "}) {
            h=service(editor);listener=request(h);listener.onReadyForSpeech(new Bundle());h.requestKeyboard();
            commits=editor.commits;listener.onResults(result(empty));listener.onResults(result(empty));
            assert h.switches==1 && editor.commits==commits : "empty final lost or duplicated keyboard switch";
        }
        h=service(editor);listener=request(h);h.requestKeyboard();field(h,"editorEpoch",1L);
        listener.onError(SpeechRecognizer.ERROR_NO_MATCH);assert h.switches==0 : "stale no-speech switched the new editor";
        h=service(editor);listener=request(h);h.requestKeyboard();h.connection=new Editor().connection;
        listener.onError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT);assert h.switches==0 : "no-speech switched a replacement connection";
        h=service(editor);listener=request(h);h.requestKeyboard();h.shown=false;
        listener.onResults(result(""));assert h.switches==0 : "hidden IME switched keyboards";
        h=service(editor);listener=request(h);h.requestKeyboard();abort.invoke(h);
        listener.onError(SpeechRecognizer.ERROR_NO_MATCH);assert h.switches==0 : "cancelled switch survived no-speech";
        System.out.println("Actual IME editor-delegated deletion, field actions, privacy, busy keys, deferred switching and failed-insert recovery passed");
    }
}
