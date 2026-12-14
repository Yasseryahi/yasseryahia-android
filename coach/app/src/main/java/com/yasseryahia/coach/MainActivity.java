package com.yasseryahia.coach;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.CameraInfo;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.CompositionSettings;
import androidx.camera.core.ConcurrentCamera;
import androidx.camera.core.Preview;
import androidx.camera.core.UseCaseGroup;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.video.FallbackStrategy;
import androidx.camera.video.FileOutputOptions;
import androidx.camera.video.PendingRecording;
import androidx.camera.video.Quality;
import androidx.camera.video.QualitySelector;
import androidx.camera.video.Recorder;
import androidx.camera.video.Recording;
import androidx.camera.video.VideoCapture;
import androidx.camera.video.VideoRecordEvent;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * مسجّل الحصص — المرحلة الأولى من «المدرب الذكي».
 * الموبايل على التابلوه بالعرض: بيسجّل الطريق (الكاميرا الخلفية) + وش السواق (الأمامية، صورة صغيرة في الركن)
 * في فيديو واحد بالصوت، ومعاه ملفين CSV للـ GPS والحسّاسات. بعد الحصة: «ارفع» → السيرفر.
 * لو الموبايل مايقدرش يشغّل الكاميرتين مع بعض → الكاميرا الخلفية بس (ومكتوب ده على الشاشة).
 */
public class MainActivity extends AppCompatActivity {
    private static final int REQ = 7;
    private PreviewView previewView;
    private TextView status, timer;
    private Button recBtn, listBtn;
    private LinearLayout listPanel, listRows;
    private ProcessCameraProvider provider;
    private VideoCapture<Recorder> videoCapture;
    private Recording recording;
    private SensorLogger sensors;
    private String mode = "";
    private String currentBase;
    private long recStart;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private volatile boolean uploading;
    private SharedPreferences prefs;

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private Button button(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(18);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        b.setPadding(dp(22), dp(12), dp(22), dp(12));
        return b;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("coach", MODE_PRIVATE);
        sensors = new SensorLogger(this);

        FrameLayout root = new FrameLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        previewView = new PreviewView(this);
        previewView.setImplementationMode(PreviewView.ImplementationMode.COMPATIBLE);
        root.addView(previewView, new FrameLayout.LayoutParams(-1, -1));

        timer = new TextView(this);
        timer.setTextColor(Color.WHITE);
        timer.setTextSize(22);
        timer.setTypeface(Typeface.DEFAULT_BOLD);
        timer.setShadowLayer(6, 0, 0, Color.BLACK);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tl.setMargins(dp(16), dp(12), dp(16), 0);
        root.addView(timer, tl);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(14), dp(10), dp(14), dp(10));
        bar.setBackgroundColor(0xAA000000);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(14);
        bar.addView(status, new LinearLayout.LayoutParams(0, -2, 1f));
        listBtn = button("الحصص المتسجّلة", 0xFF374151);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-2, -2);
        bl.setMarginStart(dp(10));
        bar.addView(listBtn, bl);
        recBtn = button("ابدأ التسجيل", 0xFFDC2626);
        bar.addView(recBtn, new LinearLayout.LayoutParams(bl));
        root.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        // لوحة الحصص المتسجّلة
        listPanel = new LinearLayout(this);
        listPanel.setOrientation(LinearLayout.VERTICAL);
        listPanel.setBackgroundColor(0xF2111827);
        listPanel.setPadding(dp(18), dp(14), dp(18), dp(14));
        listPanel.setVisibility(View.GONE);
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView ht = new TextView(this);
        ht.setText("الحصص المتسجّلة");
        ht.setTextColor(Color.WHITE);
        ht.setTextSize(20);
        ht.setTypeface(Typeface.DEFAULT_BOLD);
        head.addView(ht, new LinearLayout.LayoutParams(0, -2, 1f));
        Button upAll = button("ارفع الكل", 0xFF2563EB);
        head.addView(upAll);
        Button close = button("رجوع", 0xFF374151);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.setMarginStart(dp(8));
        head.addView(close, cl);
        listPanel.addView(head);
        ScrollView sv = new ScrollView(this);
        listRows = new LinearLayout(this);
        listRows.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listRows);
        LinearLayout.LayoutParams svl = new LinearLayout.LayoutParams(-1, 0, 1f);
        svl.topMargin = dp(10);
        listPanel.addView(sv, svl);
        root.addView(listPanel, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);

        recBtn.setOnClickListener(v -> { if (recording == null) startRec(); else stopRec(); });
        listBtn.setOnClickListener(v -> { if (recording == null) showList(); });
        close.setOnClickListener(v -> listPanel.setVisibility(View.GONE));
        upAll.setOnClickListener(v -> uploadAll());

        String[] perms = {Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION};
        boolean all = true;
        for (String p : perms) if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) all = false;
        if (all) startCamera(); else ActivityCompat.requestPermissions(this, perms, REQ);
        ui.post(tick);
        if (code().isEmpty()) askCode();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else status.setText("لازم تسمح للكاميرا علشان التسجيل يشتغل");
    }

    private String code() { return prefs.getString("code", ""); }

    private void askCode() {
        EditText in = new EditText(this);
        in.setInputType(InputType.TYPE_CLASS_NUMBER);
        in.setHint("الرمز (٨ أرقام)");
        in.setGravity(Gravity.CENTER);
        new AlertDialog.Builder(this)
                .setTitle("رمز الجهاز")
                .setMessage("اكتب الرمز اللي اتبعتلك مرة واحدة بس — بيه الحصص بترتفع على السيرفر.")
                .setView(in)
                .setCancelable(false)
                .setPositiveButton("حفظ", (d, w) -> {
                    String c = in.getText().toString().trim();
                    io.execute(() -> {
                        boolean ok = Uploader.checkCode(c);
                        ui.post(() -> {
                            if (ok) { prefs.edit().putString("code", c).apply(); Toast.makeText(this, "تمام، الجهاز اتسجّل", Toast.LENGTH_LONG).show(); }
                            else { Toast.makeText(this, "الرمز غلط أو مفيش نت — جرّب تاني", Toast.LENGTH_LONG).show(); askCode(); }
                        });
                    });
                })
                .setNegativeButton("بعدين", null)
                .show();
    }

    private void startCamera() {
        ListenableFuture<ProcessCameraProvider> f = ProcessCameraProvider.getInstance(this);
        f.addListener(() -> {
            try {
                provider = f.get();
                bindCameras();
            } catch (Exception e) {
                status.setText("الكاميرا ماشتغلتش: " + e.getMessage());
            }
        }, ContextCompat.getMainExecutor(this));
    }

    /** الكاميرتين مع بعض (الطريق + الوش في الركن) لو الموبايل بيدعم، وإلا الخلفية بس */
    private void bindCameras() {
        provider.unbindAll();
        Recorder recorder = new Recorder.Builder()
                .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                .setTargetVideoEncodingBitRate(2_500_000)
                .build();
        videoCapture = VideoCapture.withOutput(recorder);
        Preview preview = new Preview.Builder().build();
        preview.setSurfaceProvider(previewView.getSurfaceProvider());

        CameraSelector back = null, front = null;
        try {
            for (List<CameraInfo> combo : provider.getAvailableConcurrentCameraInfos()) {
                CameraSelector b = null, fr = null;
                for (CameraInfo ci : combo) {
                    if (ci.getLensFacing() == CameraSelector.LENS_FACING_BACK && b == null) b = ci.getCameraSelector();
                    if (ci.getLensFacing() == CameraSelector.LENS_FACING_FRONT && fr == null) fr = ci.getCameraSelector();
                }
                if (b != null && fr != null) { back = b; front = fr; break; }
            }
        } catch (Exception ignored) { }

        if (back != null) {
            try {
                UseCaseGroup group = new UseCaseGroup.Builder().addUseCase(preview).addUseCase(videoCapture).build();
                ConcurrentCamera.SingleCameraConfig primary = new ConcurrentCamera.SingleCameraConfig(back, group,
                        new CompositionSettings.Builder().setAlpha(1f).setOffset(0f, 0f).setScale(1f, 1f).build(), this);
                // الوش: ربع الشاشة في الركن اللي فوق (إحداثيات من -1 لـ 1)
                ConcurrentCamera.SingleCameraConfig secondary = new ConcurrentCamera.SingleCameraConfig(front, group,
                        new CompositionSettings.Builder().setAlpha(1f).setOffset(-0.72f, 0.68f).setScale(0.26f, 0.30f).build(), this);
                provider.bindToLifecycle(Arrays.asList(primary, secondary));
                mode = "الكاميرتين (الطريق + الوش)";
                status.setText("جاهز — " + mode);
                return;
            } catch (Exception e) {
                provider.unbindAll();
                // نكمّل على الكاميرا الواحدة تحت
                preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                recorder = new Recorder.Builder()
                        .setQualitySelector(QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
                        .setTargetVideoEncodingBitRate(2_500_000)
                        .build();
                videoCapture = VideoCapture.withOutput(recorder);
            }
        }
        try {
            provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, videoCapture);
            mode = "الكاميرا الخلفية بس (الموبايل ده مابيشغّلش الكاميرتين مع بعض)";
            status.setText("جاهز — " + mode);
        } catch (Exception e) {
            status.setText("الكاميرا ماشتغلتش: " + e.getMessage());
        }
    }

    private File dir() {
        File d = new File(getExternalFilesDir(null), "lessons");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    @SuppressLint("MissingPermission")
    private void startRec() {
        if (videoCapture == null) { Toast.makeText(this, "الكاميرا لسه ماشتغلتش", Toast.LENGTH_SHORT).show(); return; }
        if (dir().getUsableSpace() < 1_500_000_000L) { Toast.makeText(this, "المساحة الفاضية أقل من ١.٥ جيجا — امسح حصص اترفعت الأول", Toast.LENGTH_LONG).show(); return; }
        currentBase = "lesson_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        File out = new File(dir(), currentBase + ".mp4");
        try { sensors.start(dir(), currentBase); } catch (Exception e) { Toast.makeText(this, "الحسّاسات: " + e.getMessage(), Toast.LENGTH_SHORT).show(); }
        PendingRecording pr = videoCapture.getOutput().prepareRecording(this, new FileOutputOptions.Builder(out).build());
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) pr = pr.withAudioEnabled();
        recording = pr.start(ContextCompat.getMainExecutor(this), ev -> {
            if (ev instanceof VideoRecordEvent.Finalize) {
                VideoRecordEvent.Finalize fin = (VideoRecordEvent.Finalize) ev;
                if (fin.hasError() && fin.getError() != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE)
                    Toast.makeText(this, "التسجيل وقف بخطأ " + fin.getError(), Toast.LENGTH_LONG).show();
                prefs.edit().putString("mode_" + currentBase, mode).apply();
            }
        });
        recStart = SystemClock.elapsedRealtime();
        recBtn.setText("وقّف");
        ((GradientDrawable) recBtn.getBackground()).setColor(0xFF111827);
        listBtn.setEnabled(false);
        listBtn.setAlpha(0.4f);
    }

    private void stopRec() {
        if (recording != null) { recording.stop(); recording = null; }
        sensors.stop();
        recBtn.setText("ابدأ التسجيل");
        ((GradientDrawable) recBtn.getBackground()).setColor(0xFFDC2626);
        listBtn.setEnabled(true);
        listBtn.setAlpha(1f);
        timer.setText("");
        Toast.makeText(this, "اتحفظت — ارفعها من «الحصص المتسجّلة» على واي فاي", Toast.LENGTH_LONG).show();
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (recording != null) {
                long s = (SystemClock.elapsedRealtime() - recStart) / 1000;
                Location l = sensors.lastLocation();
                String gps = l == null ? "مستني الـ GPS" : String.format(Locale.US, "%.0f كم/س", l.getSpeed() * 3.6f);
                timer.setText(String.format(Locale.US, "● %d:%02d:%02d   %s", s / 3600, (s / 60) % 60, s % 60, gps));
                status.setText("بيسجّل — " + mode);
            }
            ui.postDelayed(this, 1000);
        }
    };

    // ─────────────── الحصص المتسجّلة والرفع ───────────────

    private TreeMap<String, List<File>> lessons() {
        TreeMap<String, List<File>> m = new TreeMap<>((a, b) -> b.compareTo(a));
        File[] fs = dir().listFiles();
        if (fs == null) return m;
        for (File f : fs) {
            String n = f.getName();
            if (!n.startsWith("lesson_")) continue;
            String base = n.replaceAll("(_gps|_imu)?\\.(mp4|csv)$", "");
            m.computeIfAbsent(base, k -> new ArrayList<>()).add(f);
        }
        return m;
    }

    private String mb(long b) { return String.format(Locale.US, "%.0f ميجا", b / 1048576.0); }

    private void showList() {
        listPanel.setVisibility(View.VISIBLE);
        listRows.removeAllViews();
        TreeMap<String, List<File>> m = lessons();
        if (m.isEmpty()) {
            TextView t = new TextView(this);
            t.setText("لسه مفيش حصص متسجّلة.");
            t.setTextColor(Color.LTGRAY);
            t.setTextSize(16);
            listRows.addView(t);
            return;
        }
        for (String base : m.keySet()) {
            long size = 0;
            for (File f : m.get(base)) size += f.length();
            boolean done = prefs.getBoolean("done_" + base, false);
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            TextView t = new TextView(this);
            String when = base.replace("lesson_", "");
            String pretty = when.length() >= 15 ? when.substring(6, 8) + "/" + when.substring(4, 6) + "  " + when.substring(9, 11) + ":" + when.substring(11, 13) : when;
            t.setText(pretty + "   ·   " + mb(size) + (done ? "   ·   اترفعت ✓" : ""));
            t.setTextColor(Color.WHITE);
            t.setTextSize(16);
            t.setTag(base);
            row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            Button b = button(done ? "امسح من الموبايل" : "ارفع", done ? 0xFF374151 : 0xFF2563EB);
            b.setTextSize(14);
            b.setOnClickListener(v -> {
                if (prefs.getBoolean("done_" + base, false)) {
                    new AlertDialog.Builder(this).setMessage("تمسح الحصة دي من الموبايل؟ (هي موجودة على السيرفر)")
                            .setPositiveButton("امسح", (d, w) -> { for (File f : m.get(base)) f.delete(); showList(); })
                            .setNegativeButton("لأ", null).show();
                } else upload(Arrays.asList(base));
            });
            row.addView(b);
            listRows.addView(row);
        }
    }

    private void uploadAll() {
        List<String> todo = new ArrayList<>();
        for (String base : lessons().keySet()) if (!prefs.getBoolean("done_" + base, false)) todo.add(base);
        if (todo.isEmpty()) { Toast.makeText(this, "كله اترفع", Toast.LENGTH_SHORT).show(); return; }
        upload(todo);
    }

    private void upload(List<String> bases) {
        if (code().isEmpty()) { askCode(); return; }
        if (uploading) { Toast.makeText(this, "فيه رفع شغّال", Toast.LENGTH_SHORT).show(); return; }
        uploading = true;
        final TextView st = new TextView(this);
        st.setTextColor(0xFF93C5FD);
        st.setTextSize(15);
        listRows.addView(st, 0);
        io.execute(() -> {
            TreeMap<String, List<File>> m = lessons();
            String err = null;
            for (String base : bases) {
                List<File> files = m.get(base);
                if (files == null) continue;
                try {
                    for (File f : files) {
                        if (f.getName().endsWith(".mp4") && f.length() == 0) continue;
                        Uploader.uploadFile(code(), f, (name, done, total) -> ui.post(() ->
                                st.setText("بيرفع " + name + "  " + (total > 0 ? (100 * done / total) : 100) + "%  (" + mb(done) + " من " + mb(total) + ")")));
                    }
                    Uploader.markDone(code(), base, prefs.getString("mode_" + base, ""));
                    prefs.edit().putBoolean("done_" + base, true).apply();
                } catch (Exception e) {
                    err = e.getMessage();
                    break;
                }
            }
            final String fe = err;
            ui.post(() -> {
                uploading = false;
                if (fe != null) Toast.makeText(this, "الرفع وقف: " + fe + " — دوس «ارفع» تاني وهيكمّل من مكانه", Toast.LENGTH_LONG).show();
                else Toast.makeText(this, "اترفعت ✓", Toast.LENGTH_LONG).show();
                if (listPanel.getVisibility() == View.VISIBLE) showList();
            });
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        // التطبيق لازم يفضل مفتوح وقت التسجيل (الشاشة مابتطفيش). لو اتقفل، الفيديو بيتحفظ لحد اللحظة دي.
        if (recording != null && isFinishing()) stopRec();
    }

    @Override
    protected void onDestroy() {
        if (recording != null) stopRec();
        super.onDestroy();
    }
}
