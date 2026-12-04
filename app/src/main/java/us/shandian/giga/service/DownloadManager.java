package us.shandian.giga.service;

import android.content.Context;
import android.app.ActivityManager;
import android.util.AtomicFile;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.DiffUtil;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import us.shandian.giga.get.DownloadMission;
import us.shandian.giga.get.FinishedMission;
import us.shandian.giga.get.Mission;
import us.shandian.giga.get.sqlite.FinishedMissionStore;
import us.shandian.giga.postprocessing.PendingDownloadCheckpoint;
import org.schabi.newpipe.streams.io.StoredDirectoryHelper;
import org.schabi.newpipe.streams.io.StoredFileHelper;
import us.shandian.giga.util.Utility;

import static org.schabi.newpipe.BuildConfig.DEBUG;
import static us.shandian.giga.get.DownloadMission.ERROR_NOTHING;
import static us.shandian.giga.get.DownloadMission.ERROR_PROGRESS_LOST;

public class DownloadManager {
    private static final String TAG = DownloadManager.class.getSimpleName();

    enum NetworkState { Unavailable, Operating, MeteredOperating }

    public static final int SPECIAL_NOTHING = 0;
    public static final int SPECIAL_PENDING = 1;
    public static final int SPECIAL_FINISHED = 2;

    public static final String TAG_AUDIO = "audio";
    public static final String TAG_VIDEO = "video";
    private static final String DOWNLOADS_METADATA_FOLDER = "pending_downloads";

    private final FinishedMissionStore mFinishedMissionStore;
    private final FinishedDeletionReceipts mFinishedDeletions;

    private final ArrayList<DownloadMission> mMissionsPending = new ArrayList<>();
    private final ArrayList<FinishedMission> mMissionsFinished;

    private volatile Handler mHandler;
    private volatile boolean timeoutSuspended;
    private volatile boolean serviceAttached = true;
    private volatile CompletableFuture<Void> timeoutPause;
    private final File mPendingMissionsDir;

    private NetworkState mLastNetworkStatus = NetworkState.Unavailable;

    int mPrefMaxRetry;
    boolean mPrefMeteredDownloads;
    boolean mPrefQueueLimit;
    private boolean mSelfMissionsControl;

    StoredDirectoryHelper mMainStorageAudio;
    StoredDirectoryHelper mMainStorageVideo;

    /**
     * Create a new instance.
     *
     * @param context      Context for the data source for finished downloads
     * @param handler      Thread required for Messaging
     * @param storageVideo main storage for video downloads
     * @param storageAudio main storage for audio downloads
     */
    DownloadManager(@NonNull final Context context, final Handler handler,
                    final StoredDirectoryHelper storageVideo,
                    final StoredDirectoryHelper storageAudio) {
        if (DEBUG) {
            Log.d(TAG, "new DownloadManager instance. 0x" + Integer.toHexString(this.hashCode()));
        }

        mFinishedMissionStore = new FinishedMissionStore(context);
        mFinishedDeletions = new FinishedDeletionReceipts(context.getFilesDir());
        mHandler = handler;
        mMainStorageAudio = storageAudio;
        mMainStorageVideo = storageVideo;
        mMissionsFinished = loadFinishedMissions();
        mPendingMissionsDir = getPendingDir(context);

        loadPendingMissions(context);
    }

    /** Close every admission path before scheduling potentially slow checkpoint writes. */
    void suspendForTimeout() {
        timeoutSuspended = true;
        if (timeoutPause == null) {
            timeoutPause = CompletableFuture.runAsync(() -> pauseAllMissions(true),
                    task -> new Thread(task, "DownloadTimeoutPause").start());
        }
    }

    boolean isTimeoutSuspended() {
        return timeoutSuspended;
    }

    /**
     * A stopped but still bound service must not leave the Resume button permanently inert.
     * @param retry explicit user action to retry after the pending checkpoint completes
     * @return whether download admission is open now
     */
    private boolean resumeAfterTimeout(final Runnable retry) {
        if (!timeoutSuspended) {
            return true;
        }
        if (!serviceAttached) {
            return false;
        }
        final ActivityManager.RunningAppProcessInfo process =
                new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(process);
        if (process.importance != ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) {
            return false;
        }
        final CompletableFuture<Void> pause = timeoutPause;
        if (pause != null && !pause.isDone()) {
            pause.thenRun(() -> {
                final Handler handler = mHandler;
                if (handler != null) {
                    handler.post(retry);
                }
            });
            return false;
        }
        if (pause != null && pause.isCompletedExceptionally()) {
            return false;
        }
        timeoutPause = null;
        timeoutSuspended = false;
        return true;
    }

    // Retain one owner of in-flight files if Android recreates the service before cleanup ends.
    void attachHandler(final Handler handler) {
        serviceAttached = handler != null;
        // Workers must retain a live, service-independent completion sink while stopped.
        // Dropping FINISHED would leave a completed download stranded in the pending list.
        final Handler next = handler != null ? handler
                : new Handler(Looper.getMainLooper(), this::handleDetachedMessage);
        mHandler = next;
        synchronized (this) {
            for (final DownloadMission mission : new ArrayList<>(mMissionsPending)) {
                mission.mHandler = next;
                // Reconcile a completion posted to the previous service just as it died.
                if (handler != null && mission.isFinished() && !mission.isDeletionPending()) {
                    setFinished(mission);
                }
            }
        }
    }

    private boolean handleDetachedMessage(final Message message) {
        if (message.what == DownloadManagerService.MESSAGE_FINISHED) {
            final DownloadMission mission = (DownloadMission) message.obj;
            if (!mission.isDeletionPending()) {
                setFinished(mission);
            }
        }
        return true;
    }

    /**
     * Checkpoints are serialized objects, and a checkpoint names the addresses to download
     * and the file to write. They are kept in internal storage, which no other app can write
     * to. Older builds kept them in the external files directory, which other apps could
     * reach on Android 8 to 10. That directory is never read: nothing tells a checkpoint
     * this app wrote from one that was put there, also not after an upgrade of Android.
     *
     * @param context the context of the application
     * @return the directory of the checkpoints of unfinished downloads
     */
    private static File getPendingDir(@NonNull final Context context) {
        final File dir = new File(context.getFilesDir(), DOWNLOADS_METADATA_FOLDER);
        if (testDir(dir)) {
            return dir;
        }

        throw new RuntimeException("path to pending downloads are not accessible");
    }

    private static boolean testDir(@Nullable final File dir) {
        if (dir == null) {
            return false;
        }

        try {
            if (!Utility.mkdir(dir, false)) {
                Log.e(TAG, "testDir() cannot create the directory in path: "
                        + dir.getAbsolutePath());
                return false;
            }

            final File tmp = new File(dir, ".tmp");
            if (!tmp.createNewFile()) {
                return false;
            }
            return tmp.delete(); // if the file was created, SHOULD BE deleted too
        } catch (Exception e) {
            Log.e(TAG, "testDir() failed: " + dir.getAbsolutePath(), e);
            return false;
        }
    }

    /**
     * Loads finished missions and forgets files whose absence can be established. Inaccessible
     * providers must not erase the only entry from which deletion can be retried.
     *
     * @return retained finished entries, including uncommitted missing-file cleanup
     */
    private ArrayList<FinishedMission> loadFinishedMissions() {
        final ArrayList<FinishedMission> finishedMissions =
                mFinishedMissionStore.loadFinishedMissions();

        // Preserve entries if provider availability or database cleanup is uncertain.
        for (int i = finishedMissions.size() - 1; i >= 0; i--) {
            final FinishedMission mission = finishedMissions.get(i);

            mission.mediaDeleted = mFinishedDeletions.contains(mission);
            if (!mission.mediaDeleted && mission.storage.isAbsent()) {
                if (DEBUG) {
                    Log.d(TAG, "downloaded file removed: " + mission.storage.getName());
                }

                try {
                    mFinishedMissionStore.deleteMission(mission);
                    finishedMissions.remove(i);
                } catch (final RuntimeException e) {
                    Log.w(TAG, "Unable to prune missing finished download", e);
                }
            }
        }

        return finishedMissions;
    }

    private void loadPendingMissions(final Context ctx) {
        final File[] subs = mPendingMissionsDir.listFiles();

        if (subs == null) {
            Log.e(TAG, "listFiles() returned null");
            return;
        }
        if (subs.length < 1) {
            return;
        }
        if (DEBUG) {
            Log.d(TAG, "Loading pending downloads from directory: "
                    + mPendingMissionsDir.getAbsolutePath());
        }

        final File tempDir = pickAvailableTemporalDir(ctx);
        Log.i(TAG, "using '" + tempDir + "' as temporal directory");

        for (final File sub : subs) {
            if (!sub.isFile()) {
                continue;
            }
            final String name = sub.getName();
            if (name.equals(".tmp") || name.equals(".bak") || name.endsWith(".new")) {
                continue;
            }
            final File checkpoint = name.endsWith(".bak")
                    ? new File(mPendingMissionsDir, name.substring(0, name.length() - 4))
                    : sub;
            // AtomicFile.openRead() restores backups left by an interrupted write.
            if (checkpoint != sub && checkpoint.exists()) {
                continue;
            }

            final DownloadMission mis = PendingDownloadCheckpoint.read(checkpoint);
            if (mis == null) {
                // An unreadable checkpoint may become readable on the next launch.
                Log.w(TAG, "Unable to load pending checkpoint: " + checkpoint);
                continue;
            }
            mis.restoreProgress();
            mis.metadata = checkpoint;
            mis.checkpointReady = true;

            if (mis.isDeletionPending()) {
                // A failed deletion must not recreate media or publish a late finished row.
                mis.storage = mis.storage == null
                        ? new StoredFileHelper(null, checkpoint.getName(), null, "")
                        : StoredFileHelper.deserializeForDeletion(mis.storage, ctx);
                mis.threads = new Thread[0];
                mis.mHandler = mHandler;
                mMissionsPending.add(mis);
                continue;
            }

            // Replaying a finished checkpoint after a crash is safe and retryable.
            if (mis.isFinished()) {
                try {
                    mis.storage = StoredFileHelper.deserialize(mis.storage, ctx);
                } catch (Exception ex) {
                    Log.e(TAG, "Failed to restore finished checkpoint storage: " + checkpoint, ex);
                }
                if (!setFinished(mis)) {
                    mis.threads = new Thread[0];
                    mis.maxRetry = mPrefMaxRetry;
                    mis.mHandler = mHandler;
                    mMissionsPending.add(mis);
                }
                continue;
            }

            // Discard missions without storage unless progress loss was already recorded;
            // keep other invalid-storage missions for a recovery attempt.
            if (mis.hasInvalidStorage() && mis.errCode != ERROR_PROGRESS_LOST) {
                // A mission without storage cannot be deserialized or recovered here.
                if (mis.storage == null) {
                    new AtomicFile(checkpoint).delete();
                    continue;
                }
            }

            mis.threads = new Thread[0];

            boolean exists;
            try {
                mis.storage = StoredFileHelper.deserialize(mis.storage, ctx);
                exists = !mis.storage.isInvalid() && mis.storage.existsAsFile();
            } catch (Exception ex) {
                Log.e(TAG, "Failed to load the file source of " + mis.storage.toString(), ex);
                // Don't invalidate storage immediately - try to recover first
                exists = false;
            }

            if (mis.isPsRunning()) {
                if (mis.psAlgorithm.worksOnSameFile) {
                    // Incomplete post-processing results in a corrupted download file
                    if (exists && mis.storage.isDirect() && !mis.storage.delete()) {
                        Log.w(TAG, "Unable to delete incomplete download file: " + sub.getPath());
                    }
                }

                mis.psState = 0;
                mis.errCode = DownloadMission.ERROR_POSTPROCESSING_STOPPED;
            } else if (!exists) {
                tryRecover(mis);
                // Retain the pending mission for user-visible recovery. Mark initialized,
                // error-free missions as having lost progress after the recovery attempt.
                if (mis.isInitialized() && mis.errCode == ERROR_NOTHING) {
                    mis.resetState(true, true, ERROR_PROGRESS_LOST);
                }
            }

            if (mis.psAlgorithm != null) {
                mis.psAlgorithm.cleanupTemporalDir();
                mis.psAlgorithm.setTemporalDir(tempDir);
            }

            mis.metadata = checkpoint;
            mis.maxRetry = mPrefMaxRetry;
            mis.mHandler = mHandler;

            mMissionsPending.add(mis);
        }

        if (mMissionsPending.size() > 1) {
            Collections.sort(mMissionsPending, Comparator.comparingLong(Mission::getTimestamp));
        }
    }

    /**
     * Start a new download mission.
     *
     * @param mission the new download mission to add and run (if possible)
     */
    void startMission(final DownloadMission mission) {
        startMission(mission, true);
    }

    void startMission(final DownloadMission mission, final boolean userRequested) {
        if (userRequested) {
            resumeAfterTimeout(() -> resumeMission(mission));
        }
        synchronized (this) {
            mission.timestamp = System.currentTimeMillis();
            mission.mHandler = mHandler;
            mission.maxRetry = mPrefMaxRetry;

            // create metadata file
            while (true) {
                mission.metadata = new File(mPendingMissionsDir, String.valueOf(mission.timestamp));
                if (!mission.metadata.exists()
                        && !new File(mission.metadata.getPath() + ".bak").exists()
                        && !new File(mission.metadata.getPath() + ".new").exists()
                        && !mFinishedDeletions.exists(mission)) {
                    try {
                        if (!mission.metadata.createNewFile()) {
                            throw new RuntimeException("Can't create download metadata file");
                        }
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                    break;
                }
                mission.timestamp = Math.max(mission.timestamp + 1, System.currentTimeMillis());
            }

            mSelfMissionsControl = true;
            mMissionsPending.add(mission);

            // Never run a mission without at least one durable checkpoint to recover from.
            if (!Utility.writeToFile(mission.metadata, mission)) {
                // The mission has never downloaded bytes; leave no unreadable placeholder.
                new AtomicFile(mission.metadata).delete();
                mission.notifyError(DownloadMission.ERROR_FILE_CREATION,
                        new IOException("Unable to save download checkpoint"));
                return;
            }
            mission.checkpointReady = true;

            if (mission.storage == null) {
                // noting to do here
                mission.errCode = DownloadMission.ERROR_FILE_CREATION;
                if (mission.errObject == null) {
                    mission.errObject = new IOException("DownloadMission.storage == NULL");
                }
                return;
            }

            final boolean start = !mPrefQueueLimit || getRunningMissionsCount() < 1;

            if (!timeoutSuspended && canDownloadInCurrentNetwork() && start) {
                mission.start();
            }
        }
    }


    public void resumeMission(final DownloadMission mission) {
        if (resumeAfterTimeout(() -> resumeMission(mission))) {
            resumeMissionInternal(mission);
        }
    }

    private void resumeMissionInternal(final DownloadMission mission) {
        synchronized (mission) {
            if (timeoutSuspended || mission.running || mission.isDeletionPending()) {
                return;
            }
            if (!mission.checkpointReady) {
                if (mission.metadata == null || !Utility.writeToFile(mission.metadata, mission)) {
                    mission.notifyError(DownloadMission.ERROR_FILE_CREATION,
                            new IOException("Unable to save download checkpoint"));
                    return;
                }
                mission.checkpointReady = true;
            }
            mission.start();
        }
    }

    @Nullable
    public DownloadMission findPendingMission(final long timestamp) {
        synchronized (this) {
            return mMissionsPending.stream()
                    .filter(mission -> mission.timestamp == timestamp)
                    .findFirst()
                    .orElse(null);
        }
    }

    public void pauseMission(final DownloadMission mission) {
        if (mission.running) {
            mission.setEnqueued(false);
            mission.pause();
        }
    }

    /**
     * An unfinished download keeps its threads and checkpoint, which would bring a forgotten
     * entry back on completion or at the next start. Only a finished entry can be forgotten.
     *
     * @param mission the entry to forget
     * @return whether the entry can be removed while its file stays
     */
    public static boolean canDeleteEntryOnly(@Nullable final Mission mission) {
        return mission instanceof FinishedMission;
    }

    /**
     * Removes the entry only after the requested file/checkpoint and database operations succeed.
     *
     * @param mission the entry to delete
     * @param alsoDeleteFile whether to delete its file too
     * @return whether deletion completed; a failure retains the entry for retry
     */
    public boolean deleteMission(final Mission mission, final boolean alsoDeleteFile) {
        synchronized (this) {
            if (mission instanceof DownloadMission && !mMissionsPending.contains(mission)
                    || mission instanceof FinishedMission && !mMissionsFinished.contains(mission)) {
                return true; // An old callback must not delete a replacement at the same URI.
            }
            if (!alsoDeleteFile && !canDeleteEntryOnly(mission)) {
                Log.w(TAG, "Not forgetting the entry of an unfinished download");
                return false;
            }
            try {
                if (alsoDeleteFile && !mission.delete()) {
                    return false;
                }
                if (mission instanceof FinishedMission) {
                    if (alsoDeleteFile && !mFinishedDeletions.save(mission)) {
                        return false;
                    }
                    mFinishedMissionStore.deleteMission(mission);
                    mMissionsFinished.remove(mission);
                    mFinishedDeletions.remove(mission);
                    if (alsoDeleteFile && mission.storage != null) {
                        mission.storage.releasePermission();
                    }
                } else if (mission instanceof DownloadMission) {
                    mMissionsPending.remove(mission);
                }
                return true;
            } catch (final RuntimeException e) {
                Log.e(TAG, "Unable to delete download: " + mission.timestamp, e);
                return false;
            }
        }
    }

    /**
     * Removes a collision's mission before its destination is reused.
     *
     * @param storage the destination to overwrite
     * @return whether the destination is free of a previous mission
     */
    public boolean forgetMission(final StoredFileHelper storage) {
        synchronized (this) {
            final Mission mission = getAnyMission(storage);
            if (mission instanceof DownloadMission pending) {
                if (!pending.forgetForReplacement()) {
                    return false;
                }
                mMissionsPending.remove(pending);
                return true;
            }
            return mission == null || deleteMission(mission, false);
        }
    }

    public void tryRecover(final DownloadMission mission) {
        if (mission.isDeletionPending()) {
            return;
        }
        final StoredDirectoryHelper mainStorage = getMainStorage(mission.storage.getTag());

        if (!mission.storage.isInvalid() && mission.storage.create()) {
            return;
        }

        // using javaIO cannot recreate the file
        // using SAF in older devices (no tree available)
        //
        // force the user to pick again the save path
        mission.storage.invalidate();

        if (mainStorage == null) {
            return;
        }

        // if the user has changed the save path before this download, the original save path
        // will be lost
        final StoredFileHelper newStorage = mainStorage.createFile(mission.storage.getName(),
                mission.storage.getType());

        if (newStorage != null) {
            mission.storage = newStorage;
        }
    }


    /**
     * Get a pending mission by its path.
     *
     * @param storage where the file possible is stored
     * @return the mission or null if no such mission exists
     */
    @Nullable
    private DownloadMission getPendingMission(final StoredFileHelper storage) {
        for (final DownloadMission mission : mMissionsPending) {
            if (mission.storage.equals(storage)) {
                return mission;
            }
        }
        return null;
    }

    /**
     * Get the index into {@link #mMissionsFinished} of a finished mission by its path, return
     * {@code -1} if there is no such mission. This function also checks if the matched mission's
     * file is confirmed absent or empty; that entry is forgotten (like in
     * {@link #loadFinishedMissions()}) and {@code -1} is returned.
     *
     * @param storage where the file would be stored
     * @return the mission index or -1 if no such mission exists
     */
    private int getFinishedMissionIndex(final StoredFileHelper storage) {
        for (int i = 0; i < mMissionsFinished.size(); i++) {
            if (mMissionsFinished.get(i).storage.equals(storage)) {
                // If the file does not exist the mission is not valid anymore. Also checking if
                // length == 0 since the file picker may create an empty file before yielding it,
                // but that does not mean the file really belonged to a previous mission.
                if (storage.isAbsent() || storage.existsAsFile() && storage.length() == 0) {
                    if (DEBUG) {
                        Log.d(TAG, "matched downloaded file removed: " + storage.getName());
                    }

                    mFinishedMissionStore.deleteMission(mMissionsFinished.get(i));
                    mMissionsFinished.remove(i);
                    return -1; // finished mission whose associated file was removed
                }
                return i;
            }
        }

        return -1;
    }

    private Mission getAnyMission(final StoredFileHelper storage) {
        synchronized (this) {
            final Mission mission = getPendingMission(storage);
            if (mission != null) {
                return mission;
            }

            final int idx = getFinishedMissionIndex(storage);
            if (idx >= 0) {
                return mMissionsFinished.get(idx);
            }
        }

        return null;
    }

    int getRunningMissionsCount() {
        int count = 0;
        synchronized (this) {
            for (final DownloadMission mission : mMissionsPending) {
                if (mission.running && !mission.isPsFailed() && !mission.isFinished()) {
                    count++;
                }
            }
        }

        return count;
    }

    public void pauseAllMissions(final boolean force) {
        final List<DownloadMission> missions;
        synchronized (this) {
            missions = new ArrayList<>(mMissionsPending);
        }
        for (final DownloadMission mission : missions) {
            if (mission.isPsRunning() || mission.isFinished()) {
                continue;
            }
            mission.pause();
        }
    }

    public void startAllMissions() {
        if (!resumeAfterTimeout(this::startAllMissions)) {
            return;
        }
        synchronized (this) {
            for (final DownloadMission mission : mMissionsPending) {
                if (mission.running || mission.isCorrupt()) {
                    continue;
                }
                resumeMissionInternal(mission);
            }
        }
    }

    /**
     * Set a pending download as finished.
     *
     * @param mission the desired mission
     * @return {@code false} if the finished mission could not be persisted
     */
    boolean setFinished(final DownloadMission mission) {
        synchronized (this) {
            if (mission.isDeletionPending()) {
                return false;
            }
            final String path;
            try {
                path = mission.storage.getUri().toString();
                if (!mFinishedMissionStore.addFinishedMission(mission)) {
                    Log.e(TAG, "Failed to persist finished mission: " + mission.timestamp);
                    return false;
                }
            } catch (RuntimeException e) {
                Log.e(TAG, "Failed to persist finished mission: " + mission.timestamp, e);
                return false;
            }
            mMissionsPending.remove(mission);
            mMissionsFinished.removeIf(finished -> {
                if (finished.timestamp != mission.timestamp || finished.storage == null) {
                    return false;
                }
                try {
                    return finished.storage.getUri() != null
                            && path.equals(finished.storage.getUri().toString());
                } catch (RuntimeException e) {
                    Log.w(TAG, "Unable to compare finished mission paths", e);
                    return false;
                }
            });
            mMissionsFinished.add(0, new FinishedMission(mission));
            if (!mission.deleteMetadata()) {
                Log.w(TAG, "Failed to remove finished mission checkpoint: " + mission.timestamp);
            }
            return true;
        }
    }

    /**
     * runs one or multiple missions in from queue if possible.
     *
     * @return true if one or multiple missions are running, otherwise, false
     */
    boolean runMissions() {
        synchronized (this) {
            if (timeoutSuspended || mMissionsPending.size() < 1) {
                return false;
            }
            if (!canDownloadInCurrentNetwork()) {
                return false;
            }

            if (mPrefQueueLimit) {
                for (final DownloadMission mission : mMissionsPending) {
                    if (!mission.isFinished() && mission.running) {
                        return true;
                    }
                }
            }

            boolean flag = false;
            for (final DownloadMission mission : mMissionsPending) {
                if (mission.running || !mission.enqueued || mission.isFinished()) {
                    continue;
                }

                resumeMissionInternal(mission);
                if (mission.errCode != ERROR_NOTHING) {
                    continue;
                }

                if (mPrefQueueLimit) {
                    return true;
                }
                flag = true;
            }

            return flag;
        }
    }

    public MissionIterator getIterator() {
        mSelfMissionsControl = true;
        return new MissionIterator();
    }

    /**
     * Forget all finished downloads, but, doesn't delete any file.
     */
    public void forgetFinishedDownloads() {
        synchronized (this) {
            for (final FinishedMission mission : mMissionsFinished) {
                mFinishedMissionStore.deleteMission(mission);
            }
            mMissionsFinished.clear();
        }
    }

    private boolean canDownloadInCurrentNetwork() {
        if (mLastNetworkStatus == NetworkState.Unavailable) {
            return false;
        }
        return !(mPrefMeteredDownloads && mLastNetworkStatus == NetworkState.MeteredOperating);
    }

    void handleConnectivityState(final NetworkState currentStatus, final boolean updateOnly) {
        if (currentStatus == mLastNetworkStatus) {
            return;
        }

        mLastNetworkStatus = currentStatus;
        if (currentStatus == NetworkState.Unavailable) {
            return;
        }

        if (timeoutSuspended || !mSelfMissionsControl || updateOnly) {
            return; // don't touch anything without the user interaction
        }

        final boolean isMetered = mPrefMeteredDownloads
                && mLastNetworkStatus == NetworkState.MeteredOperating;

        synchronized (this) {
            for (final DownloadMission mission : mMissionsPending) {
                if (mission.isCorrupt() || mission.isPsRunning()) {
                    continue;
                }

                if (mission.running && isMetered) {
                    mission.pause();
                } else if (!mission.running && !isMetered && mission.enqueued) {
                    resumeMissionInternal(mission);
                    if (mPrefQueueLimit) {
                        break;
                    }
                }
            }
        }
    }

    void updateMaximumAttempts() {
        synchronized (this) {
            for (final DownloadMission mission : mMissionsPending) {
                mission.maxRetry = mPrefMaxRetry;
            }
        }
    }

    public boolean canRecoverMission(final DownloadMission mission) {
        if (mission == null || mission.isDeletionPending()) {
            return false;
        }

        // Can recover missions with progress lost or storage issues
        return mission.errCode == ERROR_PROGRESS_LOST
                || mission.storage == null
                || !mission.storage.existsAsFile();
    }

    public MissionState checkForExistingMission(final StoredFileHelper storage) {
        synchronized (this) {
            final DownloadMission pending = getPendingMission(storage);

            if (pending == null) {
                if (getFinishedMissionIndex(storage) >= 0) {
                    return MissionState.Finished;
                }
            } else {
                if (pending.isFinished()) {
                    return MissionState.Finished; // this never should happen (race-condition)
                } else {
                    return pending.running ? MissionState.PendingRunning : MissionState.Pending;
                }
            }
        }

        return MissionState.None;
    }

    private static boolean isDirectoryAvailable(final File directory) {
        return directory != null && directory.canWrite() && directory.exists();
    }

    static File pickAvailableTemporalDir(@NonNull final Context ctx) {
        File dir = ctx.getExternalFilesDir(null);
        if (isDirectoryAvailable(dir)) {
            return dir;
        }

        dir = ctx.getFilesDir();
        if (isDirectoryAvailable(dir)) {
            return dir;
        }

        // this never should happen
        dir = ctx.getDir("muxing_tmp", Context.MODE_PRIVATE);
        if (isDirectoryAvailable(dir)) {
            return dir;
        }

        // fallback to cache dir
        dir = ctx.getCacheDir();
        if (isDirectoryAvailable(dir)) {
            return dir;
        }

        throw new RuntimeException("Not temporal directories are available");
    }

    @Nullable
    private StoredDirectoryHelper getMainStorage(@NonNull final String tag) {
        if (tag.equals(TAG_AUDIO)) {
            return mMainStorageAudio;
        }
        if (tag.equals(TAG_VIDEO)) {
            return mMainStorageVideo;
        }

        Log.w(TAG, "Unknown download category, not [audio video]: " + tag);

        return null; // this never should happen
    }

    @SuppressWarnings("checkstyle:FinalClass")
    public class MissionIterator extends DiffUtil.Callback {
        @SuppressWarnings("checkstyle:MemberName")
        final Object FINISHED = new Object();
        @SuppressWarnings("checkstyle:MemberName")
        final Object PENDING = new Object();

        ArrayList<Object> snapshot;
        ArrayList<Object> current;
        ArrayList<Mission> hidden;

        boolean hasFinished = false;

        private MissionIterator() {
            hidden = new ArrayList<>(2);
            current = null;
            snapshot = getSpecialItems();
        }

        private ArrayList<Object> getSpecialItems() {
            synchronized (DownloadManager.this) {
                final ArrayList<Mission> pending = new ArrayList<>(mMissionsPending);
                final ArrayList<Mission> finished = new ArrayList<>(mMissionsFinished);
                final List<Mission> remove = new ArrayList<>(hidden);

                // Don't hide recoverable missions
                remove.removeIf(mission -> {
                    if (mission instanceof DownloadMission dm && canRecoverMission(dm)) {
                        return false; // Don't remove recoverable missions
                    }
                    return pending.remove(mission) || finished.remove(mission);
                });

                int fakeTotal = pending.size();
                if (fakeTotal > 0) {
                    fakeTotal++;
                }

                fakeTotal += finished.size();
                if (finished.size() > 0) {
                    fakeTotal++;
                }

                final ArrayList<Object> list = new ArrayList<>(fakeTotal);
                if (pending.size() > 0) {
                    list.add(PENDING);
                    list.addAll(pending);
                }
                if (finished.size() > 0) {
                    list.add(FINISHED);
                    list.addAll(finished);
                }

                hasFinished = finished.size() > 0;

                return list;
            }
        }

        public MissionItem getItem(final int position) {
            final Object object = snapshot.get(position);

            if (object == PENDING) {
                return new MissionItem(SPECIAL_PENDING);
            }
            if (object == FINISHED) {
                return new MissionItem(SPECIAL_FINISHED);
            }

            return new MissionItem(SPECIAL_NOTHING, (Mission) object);
        }

        public int getSpecialAtItem(final int position) {
            final Object object = snapshot.get(position);

            if (object == PENDING) {
                return SPECIAL_PENDING;
            }
            if (object == FINISHED) {
                return SPECIAL_FINISHED;
            }

            return SPECIAL_NOTHING;
        }


        public void start() {
            current = getSpecialItems();
        }

        public void end() {
            snapshot = current;
            current = null;
        }

        public void hide(final Mission mission) {
            hidden.add(mission);
        }

        public void unHide(final Mission mission) {
            hidden.remove(mission);
        }

        public boolean hasFinishedMissions() {
            return hasFinished;
        }

        /**
         * Check if exists missions running and paused. Corrupted and hidden missions are not
         * counted
         *
         * @return two-dimensional array contains the current missions state.
         * 1° entry: true if has at least one mission running
         * 2° entry: true if has at least one mission paused
         */
        public boolean[] hasValidPendingMissions() {
            boolean running = false;
            boolean paused = false;

            synchronized (DownloadManager.this) {
                for (final DownloadMission mission : mMissionsPending) {
                    if (hidden.contains(mission) || mission.isDeletionPending()
                            || mission.isCorrupt()) {
                        continue;
                    }

                    if (mission.running) {
                        running = true;
                    } else {
                        paused = true;
                    }
                }
            }

            return new boolean[]{running, paused};
        }


        @Override
        public int getOldListSize() {
            return snapshot.size();
        }

        @Override
        public int getNewListSize() {
            return current.size();
        }

        @Override
        public boolean areItemsTheSame(final int oldItemPosition, final int newItemPosition) {
            return snapshot.get(oldItemPosition) == current.get(newItemPosition);
        }

        @Override
        public boolean areContentsTheSame(final int oldItemPosition, final int newItemPosition) {
            final Object x = snapshot.get(oldItemPosition);
            final Object y = current.get(newItemPosition);

            if (x instanceof Mission && y instanceof Mission) {
                return ((Mission) x).storage.equals(((Mission) y).storage);
            }

            return false;
        }
    }

    public static class MissionItem {
        public int special;
        public Mission mission;

        MissionItem(final int s, final Mission m) {
            special = s;
            mission = m;
        }

        MissionItem(final int s) {
            this(s, null);
        }
    }

}
