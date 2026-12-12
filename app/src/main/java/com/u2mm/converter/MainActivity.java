package com.u2mm.converter;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import com.google.android.material.button.MaterialButton;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private TextView tvSelectedFile, tvLog;
    private ScrollView scrollLog;
    private MaterialButton btnPickFile, btnConvert;

    private Uri selectedInputUri = null;
    private String selectedFileName = "VINYLS_XBOX.BIN";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private final ActivityResultLauncher<Intent> openFileLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    selectedInputUri = result.getData().getData();
                    if (selectedInputUri != null) {
                        selectedFileName = getFileName(selectedInputUri);
                        tvSelectedFile.setText("File PC: " + selectedFileName);
                        btnConvert.setEnabled(true);
                        appendLog("[FILE] Dipilih: " + selectedFileName);
                    }
                }
            });

    private final ActivityResultLauncher<Intent> saveFileLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Uri outUri = result.getData().getData();
                    if (outUri != null && selectedInputUri != null) {
                        runConversion(selectedInputUri, outUri);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvSelectedFile = findViewById(R.id.tvSelectedFile);
        tvLog = findViewById(R.id.tvLog);
        scrollLog = findViewById(R.id.scrollLog);
        btnPickFile = findViewById(R.id.btnPickFile);
        btnConvert = findViewById(R.id.btnConvert);

        btnPickFile.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            openFileLauncher.launch(intent);
        });

        btnConvert.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("application/octet-stream");
            intent.putExtra(Intent.EXTRA_TITLE, "XBOX_" + selectedFileName);
            saveFileLauncher.launch(intent);
        });
    }

    private void runConversion(Uri inUri, Uri outUri) {
        btnConvert.setEnabled(false);
        btnPickFile.setEnabled(false);
        appendLog("[START] Membaca file input...");

        executor.execute(() -> {
            try (InputStream is = getContentResolver().openInputStream(inUri);
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {

                byte[] tmp = new byte[8192];
                int n;
                while ((n = is.read(tmp)) != -1) {
                    buffer.write(tmp, 0, n);
                }
                byte[] pcBytes = buffer.toByteArray();

                byte[] xboxBytes = Nv2aSwizzler.convertPcBinToXbox(pcBytes, this::appendLog);

                try (OutputStream os = getContentResolver().openOutputStream(outUri)) {
                    os.write(xboxBytes);
                    os.flush();
                }

                appendLog("[SUCCESS] File tersimpan! Siap repack ke ZZDATA.");
            } catch (Exception e) {
                appendLog("[ERROR] " + e.getMessage());
            } finally {
                runOnUiThread(() -> {
                    btnConvert.setEnabled(true);
                    btnPickFile.setEnabled(true);
                });
            }
        });
    }

    private void appendLog(String text) {
        runOnUiThread(() -> {
            tvLog.append(text + "\n");
            scrollLog.post(() -> scrollLog.fullScroll(View.FOCUS_DOWN));
        });
    }

    private String getFileName(Uri uri) {
        String name = "VINYLS.BIN";
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) name = cursor.getString(idx);
            }
        }
        return name;
    }
                      }
