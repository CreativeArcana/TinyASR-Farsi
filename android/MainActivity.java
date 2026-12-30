package ir.tinyasr.farsi;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.media.*;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;
import org.json.*;

public final class MainActivity extends Activity {
    private static native long load(String path, String vad, String para);
    private static native long begin(long model);
    private static native byte[] step(long session, short[] samples, int n);
    private static native void end(long session);
    private static native void unload(long model);
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private long model;
    private volatile boolean stop;
    private boolean running, mic, resumed, startOnResume;
    private EditText out;
    private TextView status;
    private Button record, demo, clear;
    private ProgressBar level;
    private String pending;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.main);
        out = findViewById(R.id.out);
        status = findViewById(R.id.status);
        level = findViewById(R.id.level);
        record = findViewById(R.id.record);
        demo = findViewById(R.id.demo);
        clear = findViewById(R.id.clear);
        if (saved != null) pending = saved.getString("pending");
        record.setOnClickListener(v -> {
            if (running) { requestStop(); return; }
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                start(true);
            else requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        });
        demo.setOnClickListener(v -> start(false));
        clear.setOnClickListener(v -> {
            if (out.length()>0) new AlertDialog.Builder(this).setMessage("متن پاک شود؟")
                .setPositiveButton("پاک کردن",(d,i) -> out.setText("")).setNegativeButton("انصراف",null).show();
        });
        findViewById(R.id.copy).setOnClickListener(v -> {
            if (out.length()==0) { toast("متنی برای کپی وجود ندارد."); return; }
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("TinyASR",out.getText().toString()));
            if (Build.VERSION.SDK_INT < 33) toast("متن کپی شد.");
        });
        findViewById(R.id.save).setOnClickListener(v -> {
            if (out.length()==0) { toast("متنی برای ذخیره وجود ندارد."); return; }
            pending = out.getText().toString();
            startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("text/plain").putExtra(Intent.EXTRA_TITLE,"TinyASR-"+System.currentTimeMillis()+".txt"),2);
        });
        worker.execute(() -> {
            try {
                System.loadLibrary("dictation");
                model = load(extract("fa.tzf"),extract("silero_vad.onnx"),extract("tinypar.tpar"));
                runOnUiThread(() -> reset("آمادهٔ ضبط"));
            } catch (Exception | LinkageError e) {
                android.util.Log.e("TinyASR","Model initialization",e);
                runOnUiThread(() -> status.setText("مدل بارگذاری نشد. فضای خالی دستگاه را بررسی کنید."));
            }
        });
    }

    private String extract(String name) throws IOException {
        File dir=getNoBackupFilesDir(), dst=new File(dir,"v1-"+name);
        if (!dst.exists()) {
            File tmp=File.createTempFile("asr",".tmp",dir);
            try {
                try (InputStream input=new GZIPInputStream(getAssets().open(name+".gz"),65536);
                     OutputStream output=new BufferedOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf=new byte[65536];
                    for (int n;(n=input.read(buf))!=-1;) output.write(buf,0,n);
                }
                if (!tmp.renameTo(dst) && !dst.exists()) throw new IOException("model extraction failed");
            } finally { tmp.delete(); }
        }
        return dst.getAbsolutePath();
    }

    @Override public void onRequestPermissionsResult(int code,String[] p,int[] result) {
        super.onRequestPermissionsResult(code,p,result);
        if (code!=1) return;
        if (result.length>0 && result[0]==PackageManager.PERMISSION_GRANTED) {
            if (resumed) start(true);
            else startOnResume=true;
        } else {
            new AlertDialog.Builder(this).setMessage("برای ضبط صدا، دسترسی میکروفون را در تنظیمات برنامه فعال کنید.")
                .setPositiveButton("تنظیمات",(d,i)->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))))
                .setNegativeButton("انصراف",null).show();
        }
    }

    private void start(boolean microphone) {
        if (running || !resumed || model==0) return;
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(out.getWindowToken(),0);
        out.clearFocus();
        out.setFocusable(false);
        mic=microphone;
        running=true;
        stop=false;
        demo.setEnabled(false);
        clear.setEnabled(false);
        findViewById(R.id.save).setEnabled(false);
        record.setEnabled(mic);
        if (mic) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            record.setText("■  توقف ضبط");
            record.setBackgroundTintList(ColorStateList.valueOf(0xffad3447));
            level.setProgress(0); level.setVisibility(View.VISIBLE);
        }
        status.setText(mic?"در حال روشن کردن میکروفون…":"در حال تشخیص گفتار نمونه…");
        String prefix=out.getText().toString();
        worker.execute(() -> recognize(microphone,prefix));
    }
    private void requestStop() {
        if (!running || !mic) return;
        stop=true; record.setEnabled(false);
        status.setText("در حال تکمیل متن…");
    }
    private void reset(String message) {
        running=false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        level.setVisibility(View.GONE);
        record.setBackgroundTintList(ColorStateList.valueOf(0xff006c61));
        record.setText("●  شروع ضبط");
        record.setEnabled(true);
        demo.setEnabled(true);
        clear.setEnabled(true);
        findViewById(R.id.save).setEnabled(true);
        out.setFocusableInTouchMode(true);
        status.setText(message);
    }

    private void recognize(boolean microphone, String prefix) {
        long session=0;
        AudioRecord audio=null;
        Transcript text=new Transcript(prefix);
        String msg;
        try {
            session=begin(model);
            short[] frame=new short[640];
            if (microphone) {
                int min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
                if (min<=0) throw new IOException("16kHz mono unavailable");
                audio=new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,
                    AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,Math.max(32000,min*2));
                if (!stop) {
                    audio.startRecording();
                    if (audio.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING) throw new IOException("mic unavailable");
                    runOnUiThread(() -> { if (!stop) status.setText("در حال شنیدن…"); });
                }
                int ticks=0;
                while (!stop) {
                    int n=audio.read(frame,0,frame.length);
                    if (n<=0) throw new IOException("audio read "+n);
                    if (++ticks%2==0) {
                        int peak=0;
                        for(int i=0;i<n;i++) peak=Math.max(peak,Math.abs((int)frame[i]));
                        int amplitude=Math.min(100,peak/115);
                        runOnUiThread(() -> level.setProgress(amplitude));
                    }
                    text.apply(step(session,frame,n));
                }
                audio.release(); audio=null;
            } else {
                // Raw mono PCM16 LE, 16 kHz. Same native recognition path as the microphone.
                try (DataInputStream input=new DataInputStream(new BufferedInputStream(getAssets().open("sample.pcm")))) {
                    byte[] bytes=new byte[1280];
                    int n;
                    while ((n=input.read(bytes))>0) {
                        if ((n&1)!=0) bytes[n++]=input.readByte();
                        for(int j=0;j<n/2;j++) frame[j]=(short)((bytes[2*j]&255)|(bytes[2*j+1]<<8));
                        text.apply(step(session,frame,n/2));
                    }
                }
            }
            text.apply(step(session,null,0));
            msg=text.last.isEmpty()?"گفتاری تشخیص داده نشد.":microphone?"متن آمادهٔ ویرایش است.":"متن نمونه به کادر بالا اضافه شد.";
        } catch (Exception e) {
            android.util.Log.e("TinyASR","Transcription failed",e);
            msg=microphone?"ضبط متوقف شد. دسترسی میکروفون را بررسی کنید.":"تشخیص نمونه انجام نشد.";
        } finally {
            if (audio!=null) audio.release();
            if (session!=0) end(session);
        }
        final String result=msg;
        runOnUiThread(() -> reset(result));
    }

    private final class Transcript {
        final String prefix;
        final StringBuilder committed=new StringBuilder();
        String last="";
        Transcript(String previous){ prefix=previous; }
        void append(StringBuilder b,JSONArray words) throws JSONException {
            for(int i=0;i<words.length();i++) {
                JSONObject w=words.getJSONObject(i);
                String token=w.getString("text");
                if(b.length()>0 && b.charAt(b.length()-1)!='\n' && !w.optBoolean("join") && !token.startsWith("\n")) b.append(' ');
                b.append(token);
            }
        }
        void apply(byte[] data) throws JSONException {
            if(data==null)return;
            JSONArray events=new JSONArray(new String(data,StandardCharsets.UTF_8));
            StringBuilder draft=null;
            boolean changed=false;
            for(int i=0;i<events.length();i++) {
                JSONObject e=events.getJSONObject(i);
                String kind=e.getString("type");
                if(kind.equals("partial")) {
                    draft=new StringBuilder(committed);
                    append(draft,e.getJSONArray("open")); append(draft,e.getJSONArray("tail"));
                } else if(kind.equals("replace")||kind.equals("commit")) {
                    if(kind.equals("replace")) committed.setLength(0);
                    append(committed,e.getJSONArray("words")); draft=null;
                } else continue;
                changed=true;
            }
            if(!changed)return;
            String value=(draft==null?committed:draft).toString().trim();
            if(value.equals(last))return;
            last=value;
            String next=prefix+(value.isEmpty()||prefix.isEmpty()||prefix.endsWith("\n")?"":"\n")+value;
            runOnUiThread(() -> {
                out.setText(next);
                out.setSelection(next.length());
                if (running) ((ScrollView)findViewById(R.id.root)).post(() -> {
                    ScrollView scroll=findViewById(R.id.root);
                    scroll.scrollTo(0,scroll.getChildAt(0).getHeight());
                });
            });
        }
    }
    private void toast(String message){Toast.makeText(this,message,Toast.LENGTH_SHORT).show();}
    @Override protected void onSaveInstanceState(Bundle bundle){
        if(pending!=null) bundle.putString("pending",pending);
        super.onSaveInstanceState(bundle);
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=2) return;
        String snapshot=pending; pending=null;
        if(result!=RESULT_OK||data==null||data.getData()==null||snapshot==null)return;
        worker.execute(() -> {
            try(OutputStream output=getContentResolver().openOutputStream(data.getData(),"wt")){
                output.write(snapshot.getBytes(StandardCharsets.UTF_8));
            } catch(Exception e){runOnUiThread(() -> toast("ذخیره انجام نشد."));return;}
            runOnUiThread(() -> toast("متن ذخیره شد."));
        });
    }
    @Override protected void onResume(){
        super.onResume(); resumed=true;
        if (startOnResume) { startOnResume=false; start(true); }
    }
    @Override protected void onPause(){resumed=false;requestStop();super.onPause();}
    @Override protected void onDestroy(){
        stop=true;
        worker.execute(() -> {if(model!=0)unload(model);});
        worker.shutdown();
        super.onDestroy();
    }
}
