package com.fanxin.jianji;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import android.database.Cursor;
import android.util.Xml;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.json.JSONArray;
import org.json.JSONObject;
import org.xmlpull.v1.XmlPullParser;

public class MainActivity extends Activity {
    private static final String TAG = "JianjiAndroid";
    private static final String APP_HOST = "appassets.androidplatform.net";
    private static final String START_URL = "https://appassets.androidplatform.net/assets/android-app.html";
    private static final String DOWNLOAD_FOLDER = "简记";
    private static final String XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final int REQUEST_STORAGE_PERMISSION = 4101;
    private static final int REQUEST_IMPORT_FILE = 4102;
    private static final int MAX_IMPORT_BYTES = 20 * 1024 * 1024;

    private WebView webView;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private PendingExport pendingExport;

    private static final class PendingExport {
        final String filename;
        final String mimeType;
        final byte[] bytes;

        PendingExport(String filename, String mimeType, byte[] bytes) {
            this.filename = filename;
            this.mimeType = mimeType;
            this.bytes = bytes;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView = findViewById(R.id.webView);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setSupportZoom(false);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true);
        }

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidApp");
        webView.setWebViewClient(new LocalAssetClient());
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage message) {
                Log.d(TAG, message.message() + " @" + message.lineNumber());
                return true;
            }
        });
        webView.loadUrl(START_URL);
    }

    private final class LocalAssetClient extends WebViewClient {
        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (!APP_HOST.equals(uri.getHost())) {
                return super.shouldInterceptRequest(view, request);
            }

            String path = uri.getPath();
            if (path == null || !path.startsWith("/assets/") || path.contains("..")) {
                return notFoundResponse();
            }

            String assetPath = path.substring("/assets/".length());
            try {
                InputStream inputStream = getAssets().open(assetPath);
                return new WebResourceResponse(guessMimeType(assetPath), "UTF-8", inputStream);
            } catch (IOException error) {
                Log.e(TAG, "Unable to open asset: " + assetPath, error);
                return notFoundResponse();
            }
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Uri uri = request.getUrl();
            if (APP_HOST.equals(uri.getHost())) {
                return false;
            }

            String scheme = uri.getScheme();
            if ("http".equals(scheme) || "https".equals(scheme)) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception error) {
                    Log.w(TAG, "Unable to open external URL", error);
                }
            }
            return true;
        }
    }

    private WebResourceResponse notFoundResponse() {
        byte[] body = "Not Found".getBytes(StandardCharsets.UTF_8);
        return new WebResourceResponse(
                "text/plain",
                "UTF-8",
                404,
                "Not Found",
                Collections.emptyMap(),
                new ByteArrayInputStream(body)
        );
    }

    private String guessMimeType(String path) {
        String extension = MimeTypeMap.getFileExtensionFromUrl(path);
        String mimeType = extension.isEmpty() ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        if (mimeType != null) {
            return mimeType;
        }
        if (path.endsWith(".html")) return "text/html";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".png")) return "image/png";
        return "application/octet-stream";
    }

    private final class AndroidBridge {
        @JavascriptInterface
        public void saveFile(String filename, String mimeType, String base64Data) {
            try {
                byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                String safeFilename = prepareFilename(filename);
                String safeMimeType = (mimeType == null || mimeType.trim().isEmpty()) ? XLSX_MIME : mimeType;
                runOnUiThread(() -> handleExport(new PendingExport(safeFilename, safeMimeType, bytes)));
            } catch (Exception error) {
                Log.e(TAG, "Unable to decode exported file", error);
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "账单导出失败：文件数据无效", Toast.LENGTH_SHORT).show());
            }
        }

        @JavascriptInterface
        public String getPlatform() {
            return "android";
        }

        @JavascriptInterface
        public void pickImportFile() {
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType(XLSX_MIME);
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{XLSX_MIME, "application/octet-stream"});
                try {
                    startActivityForResult(intent, REQUEST_IMPORT_FILE);
                } catch (Exception error) {
                    Log.e(TAG, "Unable to open import picker", error);
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_IMPORT_FILE) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Uri uri = data.getData();
        ioExecutor.execute(() -> {
            try {
                String filename = queryDisplayName(uri);
                byte[] bytes;
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Unable to open selected file");
                    bytes = readLimited(input, MAX_IMPORT_BYTES);
                }
                String json = parseXlsx(bytes, filename);
                deliverImportResult(json);
            } catch (Exception error) {
                Log.e(TAG, "Unable to import spreadsheet", error);
                deliverImportError(error.getMessage() == null ? "文件读取失败" : error.getMessage());
            }
        });
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        } catch (Exception error) {
            Log.w(TAG, "Unable to read selected filename", error);
        }
        return "账单.xlsx";
    }

    private byte[] readLimited(InputStream input, int maxBytes) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > maxBytes) throw new IOException("文件超过 20 MB，暂不支持导入");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private String parseXlsx(byte[] bytes, String filename) throws Exception {
        Map<String, String> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory() && (entry.getName().equals("xl/workbook.xml")
                        || entry.getName().equals("xl/_rels/workbook.xml.rels")
                        || entry.getName().equals("xl/sharedStrings.xml")
                        || entry.getName().startsWith("xl/worksheets/"))) {
                    parts.put(entry.getName(), new String(readLimited(zip, MAX_IMPORT_BYTES), StandardCharsets.UTF_8));
                }
                zip.closeEntry();
            }
        }

        String workbook = parts.get("xl/workbook.xml");
        String relationships = parts.get("xl/_rels/workbook.xml.rels");
        if (workbook == null || relationships == null) throw new IOException("这不是有效的 Excel 工作簿");
        String sheetPath = findFirstSheetPath(workbook, relationships);
        String sheetXml = parts.get(sheetPath);
        if (sheetXml == null) throw new IOException("工作簿中没有可读取的工作表");

        ArrayList<String> sharedStrings = parseSharedStrings(parts.get("xl/sharedStrings.xml"));
        JSONArray rows = parseSheetRows(sheetXml, sharedStrings);
        if (rows.length() < 2) throw new IOException("工作表中没有账单数据");

        JSONObject result = new JSONObject();
        result.put("ok", true);
        result.put("filename", filename == null ? "账单.xlsx" : filename);
        result.put("sha256", sha256(bytes));
        result.put("rows", rows);
        return result.toString();
    }

    private String findFirstSheetPath(String workbook, String relationships) throws Exception {
        String relationshipId = null;
        XmlPullParser parser = newParser(workbook);
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.getEventType() == XmlPullParser.START_TAG && "sheet".equals(parser.getName())) {
                relationshipId = parser.getAttributeValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                if (relationshipId == null) relationshipId = parser.getAttributeValue(null, "r:id");
                break;
            }
        }
        if (relationshipId == null) throw new IOException("工作簿没有工作表");

        parser = newParser(relationships);
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.getEventType() == XmlPullParser.START_TAG && "Relationship".equals(parser.getName())
                    && relationshipId.equals(parser.getAttributeValue(null, "Id"))) {
                String target = parser.getAttributeValue(null, "Target");
                if (target == null) break;
                if (target.startsWith("/")) return target.substring(1);
                if (target.startsWith("xl/")) return target;
                return "xl/" + target;
            }
        }
        throw new IOException("无法定位 Excel 工作表");
    }

    private ArrayList<String> parseSharedStrings(String xml) throws Exception {
        ArrayList<String> values = new ArrayList<>();
        if (xml == null) return values;
        XmlPullParser parser = newParser(xml);
        StringBuilder current = null;
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.getEventType() == XmlPullParser.START_TAG && "si".equals(parser.getName())) {
                current = new StringBuilder();
            } else if (parser.getEventType() == XmlPullParser.START_TAG && "t".equals(parser.getName()) && current != null) {
                current.append(parser.nextText());
            } else if (parser.getEventType() == XmlPullParser.END_TAG && "si".equals(parser.getName()) && current != null) {
                values.add(current.toString());
                current = null;
            }
        }
        return values;
    }

    private JSONArray parseSheetRows(String xml, ArrayList<String> sharedStrings) throws Exception {
        JSONArray rows = new JSONArray();
        XmlPullParser parser = newParser(xml);
        Map<Integer, String> rowValues = null;
        String cellType = null;
        StringBuilder cellValue = null;
        int cellColumn = -1;
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            int event = parser.getEventType();
            String name = parser.getName();
            if (event == XmlPullParser.START_TAG && "row".equals(name)) {
                rowValues = new HashMap<>();
            } else if (event == XmlPullParser.START_TAG && "c".equals(name) && rowValues != null) {
                cellType = parser.getAttributeValue(null, "t");
                cellColumn = columnIndex(parser.getAttributeValue(null, "r"));
                cellValue = new StringBuilder();
            } else if (event == XmlPullParser.START_TAG && ("v".equals(name) || "t".equals(name)) && cellValue != null) {
                cellValue.append(parser.nextText());
            } else if (event == XmlPullParser.END_TAG && "c".equals(name) && rowValues != null && cellValue != null) {
                String value = cellValue.toString();
                if ("s".equals(cellType)) {
                    try { value = sharedStrings.get(Integer.parseInt(value)); }
                    catch (Exception ignored) { value = ""; }
                }
                if (cellColumn >= 0) rowValues.put(cellColumn, value);
                cellType = null;
                cellValue = null;
                cellColumn = -1;
            } else if (event == XmlPullParser.END_TAG && "row".equals(name) && rowValues != null) {
                int lastColumn = rowValues.keySet().stream().mapToInt(Integer::intValue).max().orElse(-1);
                JSONArray row = new JSONArray();
                for (int index = 0; index <= lastColumn; index += 1) row.put(rowValues.getOrDefault(index, ""));
                rows.put(row);
                rowValues = null;
            }
        }
        return rows;
    }

    private int columnIndex(String cellReference) {
        if (cellReference == null) return -1;
        int index = 0;
        int digits = 0;
        for (int i = 0; i < cellReference.length(); i += 1) {
            char ch = cellReference.charAt(i);
            if (ch >= 'A' && ch <= 'Z') {
                index = index * 26 + (ch - 'A' + 1);
            } else if (ch >= 'a' && ch <= 'z') {
                index = index * 26 + (ch - 'a' + 1);
            } else {
                digits = i;
                break;
            }
        }
        return digits == 0 ? -1 : index - 1;
    }

    private XmlPullParser newParser(String xml) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
        parser.setInput(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "UTF-8");
        return parser;
    }

    private String sha256(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte value : digest) hex.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        return hex.toString();
    }

    private void deliverImportResult(String payload) {
        runOnUiThread(() -> {
            if (webView == null) return;
            webView.evaluateJavascript("window.onAndroidImportResult(JSON.parse(" + JSONObject.quote(payload) + "))", null);
        });
    }

    private void deliverImportError(String message) {
        try {
            JSONObject result = new JSONObject();
            result.put("ok", false);
            result.put("error", message);
            deliverImportResult(result.toString());
        } catch (Exception ignored) {
            runOnUiThread(() -> Toast.makeText(this, "Excel 导入失败", Toast.LENGTH_SHORT).show());
        }
    }

    private String prepareFilename(String filename) {
        String original = filename == null ? "简记账单.xlsx" : filename;
        StringBuilder safe = new StringBuilder(original.length());
        for (int index = 0; index < original.length(); index += 1) {
            char character = original.charAt(index);
            if (character < 32 || "\\/:*?\"<>|".indexOf(character) >= 0) {
                safe.append('_');
            } else {
                safe.append(character);
            }
        }
        String cleaned = safe.toString().trim();
        if (cleaned.isEmpty()) {
            cleaned = "简记账单";
        }
        if (!cleaned.toLowerCase(Locale.ROOT).endsWith(".xlsx")) {
            cleaned += ".xlsx";
        }
        return addTimeSuffix(cleaned);
    }

    private String addTimeSuffix(String filename) {
        int dot = filename.lastIndexOf('.');
        String base = dot > 0 ? filename.substring(0, dot) : filename;
        String extension = dot > 0 ? filename.substring(dot) : ".xlsx";
        String time = new SimpleDateFormat("HHmmss", Locale.US).format(new Date());
        return base + "_" + time + extension;
    }

    private void handleExport(PendingExport export) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ioExecutor.execute(() -> saveWithMediaStore(export));
            return;
        }

        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            ioExecutor.execute(() -> saveLegacy(export));
        } else {
            pendingExport = export;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQUEST_STORAGE_PERMISSION);
        }
    }

    @TargetApi(Build.VERSION_CODES.Q)
    private void saveWithMediaStore(PendingExport export) {
        Uri itemUri = null;
        boolean success = false;
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, export.filename);
            values.put(MediaStore.MediaColumns.MIME_TYPE, export.mimeType);
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DOWNLOAD_FOLDER);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);

            itemUri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (itemUri == null) {
                throw new IOException("MediaStore insert returned null");
            }

            try (OutputStream outputStream = getContentResolver().openOutputStream(itemUri)) {
                if (outputStream == null) {
                    throw new IOException("Unable to open MediaStore output stream");
                }
                outputStream.write(export.bytes);
                outputStream.flush();
            }

            values.clear();
            values.put(MediaStore.MediaColumns.IS_PENDING, 0);
            getContentResolver().update(itemUri, values, null, null);
            success = true;
        } catch (Exception error) {
            Log.e(TAG, "Unable to save export through MediaStore", error);
            if (itemUri != null) {
                getContentResolver().delete(itemUri, null, null);
            }
        }
        announceExportResult(success, export.filename);
    }

    private void saveLegacy(PendingExport export) {
        boolean success = false;
        try {
            File directory = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    DOWNLOAD_FOLDER
            );
            if (!directory.exists() && !directory.mkdirs()) {
                throw new IOException("Unable to create export directory");
            }

            File outputFile = new File(directory, export.filename);
            try (FileOutputStream outputStream = new FileOutputStream(outputFile)) {
                outputStream.write(export.bytes);
                outputStream.flush();
            }
            MediaScannerConnection.scanFile(
                    this,
                    new String[]{outputFile.getAbsolutePath()},
                    new String[]{export.mimeType},
                    null
            );
            success = true;
        } catch (Exception error) {
            Log.e(TAG, "Unable to save export to external storage", error);
        }
        announceExportResult(success, export.filename);
    }

    private void announceExportResult(boolean success, String filename) {
        runOnUiThread(() -> {
            String message = success
                    ? "账单已保存到 下载/" + DOWNLOAD_FOLDER + "/" + filename
                    : "账单导出失败，请检查存储空间";
            Toast.makeText(this, message, success ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_STORAGE_PERMISSION) {
            return;
        }
        PendingExport export = pendingExport;
        pendingExport = null;
        if (export == null) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            ioExecutor.execute(() -> saveLegacy(export));
        } else {
            Toast.makeText(this, "未授予存储权限，无法导出账单", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (webView != null) {
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        ioExecutor.shutdownNow();
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidApp");
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
