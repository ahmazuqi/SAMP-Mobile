package com.samp.mobile.launcher;

import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;

import com.android.volley.Response;
import com.android.volley.VolleyError;
import com.android.volley.toolbox.StringRequest;
import com.android.volley.toolbox.Volley;
import com.downloader.Error;
import com.downloader.OnDownloadListener;
import com.downloader.OnProgressListener;
import com.downloader.PRDownloader;
import com.downloader.PRDownloaderConfig;
import com.downloader.Progress;
import com.joom.paranoid.Obfuscate;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

@Obfuscate
public class UpdateService extends Service {

    // -----------------------------------------------------------------------
    // Change these two URLs to point at your own server.
    // client_config.json format:
    // {
    //   "client_config": {
    //     "version_code": 105,
    //     "url_launcher": "https://your-server/update.apk",
    //     "url_gamedata_zip": "https://your-server/gamedata.zip",
    //     "gamedata_version": 1
    //   }
    // }
    // Bump "gamedata_version" on the server to force all clients to
    // re-download game data automatically on next launch.
    //
    // For GitHub Releases, host client_config.json at a stable URL.
    // Recommended: use a "latest" release or a raw GitHub file.
    // Example: https://github.com/USER/REPO/releases/latest/download/client_config.json
    // -----------------------------------------------------------------------
    private static final String CONFIG_URL   = "https://github.com/ahmazuqi/SAMP-Mobile/releases/latest/download/client_config.json";
    private static final String ZIP_FILENAME = "gamedata.zip";
    private static final String SENTINEL     = "gamedata.ready";
    private static final String PREFS_NAME   = "com.samp.mobile";
    private static final String PREF_GD_VER  = "gamedata_version";

    Messenger mMessenger;
    Messenger mActivityMessenger;
    IncomingHandler mInHandler;

    public UpdateActivity.GameStatus  mGameStatus   = UpdateActivity.GameStatus.Unknown;
    public UpdateActivity.UpdateStatus mUpdateStatus = UpdateActivity.UpdateStatus.Undefined;
    public boolean mDownloadingStatus  = false;
    public String  mUpdateGameURL      = "";
    public String  mGameDataZipURL     = "";
    public int     mUpdateVersion;
    public int     mGameDataVersion    = 0; // server-supplied gamedata version

    @Override
    public void onCreate() {
        super.onCreate();
        HandlerThread handlerThread = new HandlerThread("ServiceStartArguments", 10);
        handlerThread.start();
        PRDownloader.initialize(getApplicationContext(),
                PRDownloaderConfig.newBuilder()
                        .setDatabaseEnabled(true)
                        .setReadTimeout(30000)
                        .setConnectTimeout(30000)
                        .build());
        mInHandler = new IncomingHandler(handlerThread.getLooper());
        mMessenger = new Messenger(mInHandler);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mMessenger.getBinder();
    }

    // -----------------------------------------------------------------------
    // Message handler
    // -----------------------------------------------------------------------
    class IncomingHandler extends Handler {
        public IncomingHandler(Looper looper) { super(looper); }

        @Override
        public void handleMessage(Message msg) {
            mActivityMessenger = msg.replyTo;
            if (msg.what == 0) {
                startUpdating();
            } else if (msg.what == 1) {
                startGameUpdateChecking();
            } else if (msg.what == 2) {
                updateGame();
            } else if (msg.what == 4) {
                Message obtain = Message.obtain(mInHandler, 4);
                obtain.getData().putString("status", mUpdateStatus.name());
                obtain.replyTo = mMessenger;
                trySend(mActivityMessenger, obtain);
            } else if (msg.what == 5) {
                Message obtain = Message.obtain(mInHandler, 5);
                obtain.getData().putString("status", mGameStatus.name());
                obtain.replyTo = mMessenger;
                trySend(mActivityMessenger, obtain);
            } else if (msg.what == 7) {
                startUpdating();
            }
        }
    }

    // -----------------------------------------------------------------------
    // Step 1: fetch config JSON
    // -----------------------------------------------------------------------
    void startUpdating() {
        setUpdateStatus(UpdateActivity.UpdateStatus.CheckUpdate);
        Volley.newRequestQueue(getApplicationContext()).add(
                new StringRequest(CONFIG_URL,
                        new Response.Listener<String>() {
                            @Override
                            public void onResponse(String response) {
                                try {
                                    JSONObject cfg = new JSONObject(response)
                                            .getJSONObject("client_config");
                                    mUpdateVersion   = cfg.getInt("version_code");
                                    mUpdateGameURL   = cfg.getString("url_launcher");
                                    // Support both old key and new key
                                    if (cfg.has("url_gamedata_zip")) {
                                        mGameDataZipURL = cfg.getString("url_gamedata_zip");
                                    } else if (cfg.has("url_cache_files")) {
                                        // Legacy: treat the value as a direct zip URL
                                        mGameDataZipURL = cfg.getString("url_cache_files");
                                    }
                                    // gamedata_version — bump on server to force re-download
                                    mGameDataVersion = cfg.optInt("gamedata_version", 1);

                                    if (isGameUpdateExists()) {
                                        mGameStatus = UpdateActivity.GameStatus.GameUpdateRequired;
                                    } else if (!mGameDataZipURL.isEmpty() && !isGameDataPresent()) {
                                        mGameStatus = UpdateActivity.GameStatus.UpdateRequired;
                                    } else {
                                        mGameStatus = UpdateActivity.GameStatus.Updated;
                                    }

                                    setUpdateStatus(UpdateActivity.UpdateStatus.Undefined);
                                    // notify activity
                                    Message obtain = Message.obtain(mInHandler, 5);
                                    obtain.getData().putString("status", mGameStatus.name());
                                    obtain.replyTo = mMessenger;
                                    trySend(mActivityMessenger, obtain);

                                } catch (JSONException e) {
                                    e.printStackTrace();
                                    notifyUnknown();
                                }
                            }
                        },
                        new Response.ErrorListener() {
                            @Override
                            public void onErrorResponse(VolleyError error) {
                                Log.d("UpdateService", "config fetch error: " + error);
                                notifyUnknown();
                            }
                        }));
    }

    // -----------------------------------------------------------------------
    // Step 2a: game data needs update → download zip + extract
    // -----------------------------------------------------------------------
    void startGameUpdateChecking() {
        if (!mGameDataZipURL.isEmpty()) {
            setUpdateStatus(UpdateActivity.UpdateStatus.DownloadGameData);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    downloadAndExtractZip();
                }
            }).start();
        } else {
            // No game data URL configured, go straight to launcher
            Message obtain = Message.obtain(mInHandler, 1);
            obtain.getData().putBoolean("status", true);
            obtain.replyTo = mMessenger;
            trySend(mActivityMessenger, obtain);
        }
    }

    // -----------------------------------------------------------------------
    // Step 2b: app itself needs update → download new APK
    // -----------------------------------------------------------------------
    void updateGame() {
        if (isGameUpdateExists()) {
            downloadGame();
            return;
        }
        File file = new File(getExternalFilesDir(null) + "/download/update.apk");
        Message obtain = Message.obtain(mInHandler, 2);
        obtain.getData().putBoolean("status", true);
        obtain.getData().putString("apkPath", file.getAbsolutePath());
        obtain.replyTo = mMessenger;
        trySend(mActivityMessenger, obtain);
    }

    // -----------------------------------------------------------------------
    // Download gamedata.zip then extract it
    // -----------------------------------------------------------------------
    private void downloadAndExtractZip() {
        final File destDir   = getExternalFilesDir(null);
        final File zipFile   = new File(destDir, ZIP_FILENAME);
        final String dlDir   = destDir.getAbsolutePath();

        if (zipFile.exists()) zipFile.delete();

        mDownloadingStatus = true;

        PRDownloader.download(mGameDataZipURL, dlDir, ZIP_FILENAME)
                .build()
                .setOnProgressListener(new OnProgressListener() {
                    @Override
                    public void onProgress(Progress progress) {
                        Message msg = Message.obtain(mInHandler, 4);
                        msg.getData().putString("status",
                                UpdateActivity.UpdateStatus.DownloadGameData.name());
                        msg.getData().putBoolean("withProgress", true);
                        msg.getData().putLong("current", progress.currentBytes);
                        msg.getData().putLong("total",   progress.totalBytes);
                        msg.getData().putString("filename", ZIP_FILENAME);
                        msg.getData().putLong("totalfiles", 1);
                        msg.getData().putLong("currentfile", 1);
                        msg.replyTo = mMessenger;
                        trySend(mActivityMessenger, msg);
                    }
                })
                .start(new OnDownloadListener() {
                    @Override
                    public void onDownloadComplete() {
                        mDownloadingStatus = false;
                        sendStatusText("Mengekstrak data game...");
                        // Run extract on a separate thread to avoid ANR
                        new Thread(new Runnable() {
                            @Override
                            public void run() {
                                boolean ok = extractZip(zipFile, destDir);
                                if (ok) {
                                    zipFile.delete();
                                    Log.d("UpdateService", "zip extracted OK, version=" + mGameDataVersion);
                                } else {
                                    Log.e("UpdateService", "zip extract failed, will retry on next launch");
                                    // Delete partial sentinel so next launch re-downloads
                                    new File(destDir, SENTINEL).delete();
                                }
                                Message obtain = Message.obtain(mInHandler, 1);
                                obtain.getData().putBoolean("status", true);
                                obtain.replyTo = mMessenger;
                                trySend(mActivityMessenger, obtain);
                            }
                        }).start();
                    }

                    @Override
                    public void onError(Error error) {
                        mDownloadingStatus = false;
                        Log.e("UpdateService", "zip download error, retrying…");
                        // simple retry
                        downloadAndExtractZip();
                    }
                });
    }

    // -----------------------------------------------------------------------
    // Files to skip during extraction (runtime-generated, should not overwrite)
    // -----------------------------------------------------------------------
    private static final String[] SKIP_FILES = {
        "samp_log.txt",
        // gta_sa.set and gtasatelem.set are needed by the engine — do NOT skip
        "SAMP/svlog.txt",
        "SAMP/favorites.json",
        "SAMP/sampvoice/svconfig.ini",
        "crashhandler/crash.log",
        "CINFO.BIN",
        "stream.ini"
    };

    private boolean shouldSkip(String entryName) {
        // Skip the entire storage/ subtree (wrong path, leftover from PC backup)
        if (entryName.startsWith("storage/")) return true;
        // Skip runtime files
        for (String skip : SKIP_FILES) {
            if (entryName.equalsIgnoreCase(skip)) return true;
        }
        return false;
    }

    // -----------------------------------------------------------------------
    // Unzip helper — extracts into destDir preserving internal paths.
    // All path separators are normalised to File.separator for Android.
    // -----------------------------------------------------------------------
    private boolean extractZip(File zipFile, File destDir) {
        try (ZipInputStream zis = new ZipInputStream(
                new BufferedInputStream(new FileInputStream(zipFile)))) {

            ZipEntry entry;
            byte[] buffer = new byte[65536];

            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName()
                        .replace('\\', '/')   // normalise backslash → forward slash
                        .replaceAll("/+", "/"); // remove double slashes

                // Skip unwanted files/folders
                if (shouldSkip(entryName)) {
                    zis.closeEntry();
                    continue;
                }

                // Replace forward slash with platform separator for File API
                String localPath = entryName.replace('/', File.separatorChar);
                File outFile = new File(destDir, localPath);

                // Guard against zip-slip
                if (!outFile.getCanonicalPath().startsWith(
                        destDir.getCanonicalPath() + File.separator)) {
                    Log.w("UpdateService", "Skipping unsafe entry: " + entryName);
                    zis.closeEntry();
                    continue;
                }

                if (entry.isDirectory()) {
                    outFile.mkdirs();
                } else {
                    outFile.getParentFile().mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        int len;
                        while ((len = zis.read(buffer)) > 0) {
                            fos.write(buffer, 0, len);
                        }
                    }
                }
                zis.closeEntry();

                // Report progress by filename
                Message msg = Message.obtain(mInHandler, 4);
                msg.getData().putString("status",
                        UpdateActivity.UpdateStatus.DownloadGameData.name());
                msg.getData().putBoolean("withProgress", false);
                msg.getData().putString("filename", entryName);
                msg.replyTo = mMessenger;
                trySend(mActivityMessenger, msg);
            }
            // Write sentinel so we know extraction completed successfully
            try (FileOutputStream fos = new FileOutputStream(
                    new File(destDir, "gamedata.ready"))) {
                fos.write(1);
            }
            // Mark game data as ready with current version
            markGameDataReady();
            return true;
        } catch (IOException e) {
            e.printStackTrace();
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Download updated APK
    // -----------------------------------------------------------------------
    public void downloadGame() {
        mDownloadingStatus = true;
        File file = new File(getExternalFilesDir(null) + "/download/update.apk");
        if (file.exists()) file.delete();

        PRDownloader.download(mUpdateGameURL,
                        getExternalFilesDir(null) + "/download", "update.apk")
                .build()
                .setOnProgressListener(new OnProgressListener() {
                    @Override
                    public void onProgress(Progress progress) {
                        Message msg = Message.obtain(mInHandler, 4);
                        msg.getData().putString("status",
                                UpdateActivity.UpdateStatus.DownloadGame.name());
                        msg.getData().putBoolean("withProgress", true);
                        msg.getData().putLong("current", progress.currentBytes);
                        msg.getData().putLong("total",   progress.totalBytes);
                        msg.getData().putString("filename", "update.apk");
                        msg.getData().putLong("totalfiles", 1);
                        msg.getData().putLong("currentfile", 1);
                        msg.replyTo = mMessenger;
                        trySend(mActivityMessenger, msg);
                    }
                })
                .start(new OnDownloadListener() {
                    @Override
                    public void onDownloadComplete() {
                        mDownloadingStatus = false;
                        Message obtain = Message.obtain(mInHandler, 2);
                        obtain.getData().putBoolean("status", true);
                        obtain.getData().putString("apkPath", file.getAbsolutePath());
                        obtain.replyTo = mMessenger;
                        trySend(mActivityMessenger, obtain);
                        setUpdateStatus(UpdateActivity.UpdateStatus.Undefined);
                    }

                    @Override
                    public void onError(Error error) {
                        mDownloadingStatus = false;
                        downloadGame(); // retry
                    }
                });
    }

    // -----------------------------------------------------------------------
    // Helpers
    // -----------------------------------------------------------------------

    /**
     * Returns true if game data is already downloaded AND matches the
     * server's gamedata_version. If the server bumps the version, this
     * returns false and the client re-downloads automatically.
     */
    private boolean isGameDataPresent() {
        File sentinel = new File(getExternalFilesDir(null), SENTINEL);
        if (!sentinel.exists()) return false;
        // Check stored version against server version
        SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        int localVersion = prefs.getInt(PREF_GD_VER, -1);
        boolean upToDate = (localVersion == mGameDataVersion);
        if (!upToDate) {
            Log.d("UpdateService", "gamedata version mismatch: local="
                    + localVersion + " server=" + mGameDataVersion + " → re-download");
        }
        return upToDate;
    }

    /** Call this after successful extraction to record the current version. */
    private void markGameDataReady() {
        try (FileOutputStream fos = new FileOutputStream(
                new File(getExternalFilesDir(null), SENTINEL))) {
            fos.write(1);
        } catch (IOException e) {
            e.printStackTrace();
        }
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putInt(PREF_GD_VER, mGameDataVersion)
                .apply();
        Log.d("UpdateService", "gamedata marked ready at version " + mGameDataVersion);
    }

    public boolean isGameUpdateExists() {
        try {
            PackageInfo pi = getPackageManager()
                    .getPackageInfo("com.samp.mobile", PackageManager.GET_ACTIVITIES);
            return pi.versionCode != mUpdateVersion;
        } catch (PackageManager.NameNotFoundException e) {
            e.printStackTrace();
            return false;
        }
    }

    public void setUpdateStatus(UpdateActivity.UpdateStatus status) {
        if (mUpdateStatus == status) return;
        mUpdateStatus = status;
        Message obtain = Message.obtain(mInHandler, 4);
        obtain.getData().putString("status", mUpdateStatus.name());
        obtain.replyTo = mMessenger;
        trySend(mActivityMessenger, obtain);
    }

    private void notifyUnknown() {
        mGameStatus = UpdateActivity.GameStatus.Unknown;
        Message obtain = Message.obtain(mInHandler, 5);
        obtain.getData().putString("status", mGameStatus.name());
        obtain.replyTo = mMessenger;
        trySend(mActivityMessenger, obtain);
    }

    private void sendStatusText(String text) {
        Message msg = Message.obtain(mInHandler, 4);
        msg.getData().putString("status",
                UpdateActivity.UpdateStatus.DownloadGameData.name());
        msg.getData().putBoolean("withProgress", false);
        msg.getData().putString("filename", text);
        msg.replyTo = mMessenger;
        trySend(mActivityMessenger, msg);
    }

    private void trySend(Messenger target, Message msg) {
        if (target == null) return;
        try { target.send(msg); } catch (RemoteException e) { e.printStackTrace(); }
    }
}
