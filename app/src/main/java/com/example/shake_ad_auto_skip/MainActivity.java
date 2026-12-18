package com.example.shake_ad_auto_skip;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.text.TextUtils;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

public class MainActivity extends AppCompatActivity {
    private ExecutionLog executionLog;
    private ArrayAdapter<String> adapter;
    private Button clearButton;
    private Button copyButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.enableEdgeToEdge(getWindow());
        setContentView(R.layout.activity_main);
        executionLog = new ExecutionLog(this);
        ListView list = findViewById(R.id.log_list);
        list.setEmptyView(findViewById(R.id.empty_log));
        adapter = new ArrayAdapter<>(this, R.layout.log_item);
        list.setAdapter(adapter);
        TextView hint = findViewById(R.id.log_hint);
        hint.setText(getString(R.string.log_hint, ExecutionLog.LIMIT));
        copyButton = findViewById(R.id.copy_logs);
        copyButton.setOnClickListener(v -> copyLogs());
        clearButton = findViewById(R.id.clear_log);
        clearButton.setOnClickListener(v -> {
            executionLog.clear();
            refreshLogs();
        });

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom);
            return insets;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLogs();
    }

    private void refreshLogs() {
        adapter.setNotifyOnChange(false);
        adapter.clear();
        adapter.addAll(executionLog.latest());
        adapter.notifyDataSetChanged();
        clearButton.setEnabled(!adapter.isEmpty());
        copyButton.setEnabled(!adapter.isEmpty());
    }

    private void copyLogs() {
        String text = TextUtils.join("\n\n", executionLog.latest());
        if (text.isEmpty()) {
            return;
        }
        ClipData clip = ClipData.newPlainText(getString(R.string.log_title), text);
        PersistableBundle extras = new PersistableBundle();
        extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
        clip.getDescription().setExtras(extras);
        getSystemService(ClipboardManager.class).setPrimaryClip(clip);
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, R.string.logs_copied, Toast.LENGTH_SHORT).show();
        }
    }
}
