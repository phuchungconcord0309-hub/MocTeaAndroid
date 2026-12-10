package vn.moctea.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.view.Window;
import android.widget.EditText;
import android.widget.Button;
import android.widget.FrameLayout;
import android.view.Gravity;
import android.view.View;
import android.widget.Toast;

import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.firebase.messaging.FirebaseMessaging;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private WebView webView;
    private static final String HOME = "https://moctea.netlify.app/";
    private static final String PUSH_REGISTER_URL = "https://dvsthqtpxurnvucmlxdg.supabase.co/functions/v1/moc-push";
    private static final int NOTIFICATION_PERMISSION_REQUEST = 501;
    private final ExecutorService network = Executors.newSingleThreadExecutor();
    private String currentToken;
    private Button notificationButton;
    private boolean pinDialogShowing = false;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().requestFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(android.graphics.Color.rgb(91, 55, 35));
        getWindow().setNavigationBarColor(android.graphics.Color.BLACK);

        createNotificationChannel();
        requestNotificationPermission();
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
            currentToken = token;
            String registered = getSharedPreferences("moc_tea_push", MODE_PRIVATE)
                .getString("registered_token", "");
            runOnUiThread(() -> updateNotificationButton(token, registered));
        });

        webView = new WebView(this);
        webView.setBackgroundColor(android.graphics.Color.WHITE);
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setSupportMultipleWindows(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        webView.setWebChromeClient(new WebChromeClient());
        webView.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if (host != null && (host.equals("moctea.netlify.app") || host.endsWith(".supabase.co"))) return false;
                if ("https".equals(uri.getScheme())) {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                    return true;
                }
                return false;
            }
        });
        FrameLayout root = new FrameLayout(this);
        root.addView(webView, new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ));
        Button enableNotifications = new Button(this);
        enableNotifications.setText("BẬT THÔNG BÁO ĐƠN MỚI");
        enableNotifications.setTextSize(11);
        enableNotifications.setAllCaps(false);
        enableNotifications.setTextColor(android.graphics.Color.WHITE);
        enableNotifications.setBackgroundTintList(android.content.res.ColorStateList.valueOf(android.graphics.Color.rgb(23, 61, 32)));
        FrameLayout.LayoutParams buttonParams = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START
        );
        buttonParams.setMargins(16, 0, 0, 24);
        root.addView(enableNotifications, buttonParams);
        enableNotifications.setOnClickListener(v -> {
            if (currentToken == null || currentToken.isEmpty()) {
                Toast.makeText(this, "Chưa lấy được mã thiết bị. Vui lòng thử lại sau.", Toast.LENGTH_LONG).show();
                FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
                    currentToken = token;
                    askManagerPin(token);
                });
            } else {
                askManagerPin(currentToken);
            }
        });
        notificationButton = enableNotifications;
        setContentView(root);
        if (savedInstanceState == null) webView.loadUrl(HOME);
        else webView.restoreState(savedInstanceState);
    }

    private void updateNotificationButton(String token, String registeredToken) {
        if (notificationButton == null) return;
        boolean registered = token != null && token.equals(registeredToken);
        notificationButton.setVisibility(registered ? View.GONE : View.VISIBLE);
    }

    private void askManagerPin(String token) {
        if (isFinishing() || pinDialogShowing) return;
        pinDialogShowing = true;
        EditText pinInput = new EditText(this);
        pinInput.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pinInput.setHint("Nhập mã PIN quản lý 4 số");
        pinInput.setSingleLine(true);
        new AlertDialog.Builder(this)
            .setTitle("Bật thông báo đơn hàng Mộc Tea")
            .setMessage("Nhập mã PIN xem đơn hàng để đăng ký điện thoại này nhận thông báo đơn mới.")
            .setView(pinInput)
            .setCancelable(false)
            .setNegativeButton("Để sau", (dialog, which) -> pinDialogShowing = false)
            .setPositiveButton("Đăng ký", (dialog, which) -> {
                String pin = pinInput.getText().toString().trim();
                if (!pin.matches("[0-9]{4}")) {
                    pinDialogShowing = false;
                    Toast.makeText(this, "PIN phải gồm đúng 4 chữ số.", Toast.LENGTH_LONG).show();
                    return;
                }
                registerManagerDevice(token, pin);
            })
            .setOnCancelListener(dialog -> pinDialogShowing = false)
            .show();
    }

    private void registerManagerDevice(String token, String pin) {
        network.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL url = new URL(PUSH_REGISTER_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(15000);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                JSONObject payload = new JSONObject();
                payload.put("action", "register");
                payload.put("pin", pin);
                payload.put("token", token);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(payload.toString().getBytes(StandardCharsets.UTF_8));
                }
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder response = new StringBuilder();
                if (stream != null) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = reader.readLine()) != null) response.append(line);
                    }
                }
                JSONObject result = response.length() > 0 ? new JSONObject(response.toString()) : new JSONObject();
                boolean success = status >= 200 && status < 300 && result.optBoolean("success", false);
                runOnUiThread(() -> {
                    pinDialogShowing = false;
                    if (success) {
                        getSharedPreferences("moc_tea_push", MODE_PRIVATE).edit()
                            .putString("registered_token", token).apply();
                        if (notificationButton != null) notificationButton.setVisibility(View.GONE);
                        Toast.makeText(this, "Đã đăng ký nhận thông báo đơn hàng Mộc Tea!", Toast.LENGTH_LONG).show();
                    } else {
                        String message = result.optString("error", result.optString("message", "Chưa đăng ký được. Kiểm tra PIN và cấu hình máy chủ."));
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                        if (notificationButton != null) notificationButton.setVisibility(View.VISIBLE);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    pinDialogShowing = false;
                    Toast.makeText(this, "Chưa kết nối được máy chủ thông báo. Bro thử lại sau nhé.", Toast.LENGTH_LONG).show();
                    if (notificationButton != null) notificationButton.setVisibility(View.VISIBLE);
                });
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                "moctea_orders", "Đơn hàng Mộc Tea", NotificationManager.IMPORTANCE_HIGH
            );
            channel.setDescription("Thông báo khi Mộc Tea có đơn đặt hàng mới");
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(channel);
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION_REQUEST);
        }
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        network.shutdown();
    }

    @Override public void onBackPressed() {
        if (webView != null && webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
