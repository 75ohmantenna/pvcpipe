package org.schabi.newpipe.player.cast;

import static org.schabi.newpipe.player.helper.PlayerHelper.getTimeString;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Dialog;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;

import org.schabi.newpipe.MainActivity;
import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.DialogFcastAddressBinding;
import org.schabi.newpipe.databinding.DialogFcastBinding;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.ui.VideoPlayerUi;
import org.schabi.newpipe.util.PermissionHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;

import java.util.List;

/** The picker is activity-themed, not wrapped in the video surface's white-tint theme. */
public final class FCastDialog extends DialogFragment implements FCastDiscovery.Listener {
    private static final String TAG = "fcast_dialog";
    private static final String PERMISSION_REQUESTED = "local_network_requested";
    private static final String DISMISS_AFTER_CONNECT = "dismiss_after_connect";
    private static final String SWITCHING = "switching_receiver";
    private static final int SEEK_STEPS = 1000;
    private final Runnable changed = this::render;
    private final ActivityResultLauncher<String> permission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (getActivity() instanceof MainActivity main) {
                    main.finishPlaybackPermission(MainActivity.PIP_PERMISSION_FCAST);
                }
                if (this.binding == null || !isResumed()) {
                    return;
                }
                if (granted) {
                    startDiscovery();
                }
                render();
            });
    @Nullable private DialogFcastBinding binding;
    @Nullable private CastPlayback casting;
    @Nullable private Player player;
    @Nullable private FCastDiscovery discovery;
    @Nullable private AlertDialog addressDialog;
    private boolean permissionRequested;
    private boolean dismissAfterConnect;
    private boolean switching;
    private ReceiverSlider seekSlider;
    private ReceiverSlider volumeSlider;
    private String discoveryError;

    public static void show(final FragmentManager manager) {
        if (!manager.isStateSaved() && manager.findFragmentByTag(TAG) == null) {
            new FCastDialog().show(manager, TAG);
        }
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable final Bundle savedInstanceState) {
        permissionRequested = savedInstanceState != null
                && savedInstanceState.getBoolean(PERMISSION_REQUESTED);
        dismissAfterConnect = savedInstanceState != null
                && savedInstanceState.getBoolean(DISMISS_AFTER_CONNECT);
        switching = savedInstanceState != null && savedInstanceState.getBoolean(SWITCHING);
        binding = DialogFcastBinding.inflate(getLayoutInflater());
        seekSlider = new ReceiverSlider(binding.receiverSeek, false);
        volumeSlider = new ReceiverSlider(binding.receiverVolume, true);
        binding.receiverPrevious.setOnClickListener(view -> {
            if (player != null && casting != null && casting.snapshot().previous()) {
                player.playPrevious();
            }
        });
        binding.receiverNext.setOnClickListener(view -> {
            if (player != null && casting != null && casting.snapshot().next()) {
                player.playNext();
            }
        });
        binding.receiverPlayPause.setOnClickListener(view -> {
            if (player != null && casting != null && casting.isActive()) {
                player.playPause();
            }
        });
        binding.receiverStop.setOnClickListener(view -> {
            if (player != null && casting != null && casting.isActive()) {
                player.stopPlayback();
            }
        });
        binding.switchReceiver.setOnClickListener(view -> {
            switching = !switching;
            render();
        });
        binding.reconnectReceiver.setOnClickListener(view -> {
            if (casting != null && PermissionHelper.hasLocalNetworkPermission(requireContext())) {
                dismissAfterConnect = true;
                casting.reconnect();
            }
        });
        binding.addAddress.setOnClickListener(view -> showAddressDialog());
        binding.getReceiver.setOnClickListener(view ->
                ShareUtils.openUrlInBrowser(requireContext(), "https://fcast.org/"));
        binding.allowNetwork.setOnClickListener(view -> requestNetwork());
        binding.stopCasting.setOnClickListener(view -> {
            if (casting != null) {
                dismissAfterConnect = false;
                casting.stop(false);
                dismiss();
            }
        });
        binding.playHere.setOnClickListener(view -> {
            if (casting != null) {
                dismissAfterConnect = false;
                casting.stop(true);
                dismiss();
            }
        });
        return new AlertDialog.Builder(requireContext())
                .setTitle(R.string.fcast_title)
                .setIcon(R.drawable.ic_cast)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.close, null)
                .create();
    }

    @Override
    public void onStart() {
        super.onStart();
        player = PlayerHolder.getInstance().getPlayer().orElse(null);
        if (player == null) {
            dismiss();
            return;
        }
        casting = player.getCasting();
        casting.addListener(changed);
        if (!PermissionHelper.hasLocalNetworkPermission(requireContext())
                && !permissionRequested) {
            requestNetwork();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        // Permission results and connection changes can arrive while the fragment is stopped.
        render();
    }

    private void requestNetwork() {
        permissionRequested = true;
        final Runnable launch = () -> permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK);
        if (getActivity() instanceof MainActivity main) {
            main.requestPlaybackPermission(MainActivity.PIP_PERMISSION_FCAST, launch);
        } else {
            launch.run();
        }
    }

    private void startDiscovery() {
        if (discovery == null && binding != null && casting != null
                && PermissionHelper.hasLocalNetworkPermission(requireContext())) {
            discoveryError = null;
            binding.castDevices.removeAllViews();
            discovery = new FCastDiscovery(requireContext(), this);
            discovery.start();
        }
    }

    private void stopDiscovery() {
        if (discovery != null) {
            discovery.close();
            discovery = null;
        }
    }

    @Override
    public void onStop() {
        stopDiscovery();
        if (binding != null) {
            binding.getRoot().removeCallbacks(changed);
            seekSlider.invalidate();
            volumeSlider.invalidate();
        }
        if (casting != null) {
            casting.removeListener(changed);
        }
        if (addressDialog != null) {
            addressDialog.dismiss();
            addressDialog = null;
        }
        super.onStop();
    }

    @Override
    public void onDestroyView() {
        binding = null;
        casting = null;
        player = null;
        super.onDestroyView();
    }

    @Override
    public void onDestroy() {
        if (getActivity() instanceof MainActivity main && !main.isChangingConfigurations()) {
            main.finishPlaybackPermission(MainActivity.PIP_PERMISSION_FCAST);
        }
        super.onDestroy();
    }

    @Override
    public void onSaveInstanceState(@NonNull final Bundle state) {
        super.onSaveInstanceState(state);
        state.putBoolean(PERMISSION_REQUESTED, permissionRequested);
        state.putBoolean(DISMISS_AFTER_CONNECT, dismissAfterConnect);
        state.putBoolean(SWITCHING, switching);
    }

    @Override
    public void onDevicesChanged(final List<FCastDevice> devices) {
        if (binding == null) {
            return;
        }
        binding.castDevices.removeAllViews();
        for (final FCastDevice device : devices) {
            final View item = getLayoutInflater().inflate(
                    android.R.layout.simple_list_item_2, binding.castDevices, false);
            ((TextView) item.findViewById(android.R.id.text1)).setText(device.getName());
            ((TextView) item.findViewById(android.R.id.text2)).setText(
                    device.getHost() + ":" + device.getPort());
            item.setBackground(org.schabi.newpipe.util.ThemeHelper.resolveDrawable(
                    requireContext(), android.R.attr.selectableItemBackground));
            item.setFocusable(true);
            item.setClickable(true);
            item.setEnabled(casting != null && casting.getSession().getConnectionState() != 1);
            item.setOnClickListener(view -> {
                if (casting != null && casting.getSession().getConnectionState() != 1) {
                    dismissAfterConnect = true;
                    casting.connect(device);
                    render();
                }
            });
            binding.castDevices.addView(item);
        }
    }

    @Override
    public void onError(final String message) {
        discoveryError = message;
        render();
    }

    private void render() {
        if (binding == null || casting == null || !isAdded()) {
            return;
        }
        binding.getRoot().removeCallbacks(changed);
        final CastState state = casting.snapshot();
        final int connection = state.connection();
        final boolean connected = connection == 2;
        final boolean busy = connection == 1 || state.preparing();
        final boolean allowed = PermissionHelper.hasLocalNetworkPermission(requireContext());
        if (dismissAfterConnect && connected && casting.isActive() && !casting.isPreparing()
                && !getParentFragmentManager().isStateSaved()) {
            dismissAfterConnect = false;
            if (player != null) {
                player.UIs().get(VideoPlayerUi.class)
                        .ifPresent(VideoPlayerUi::showControlsThenHide);
            }
            dismiss();
            return;
        }
        final boolean showDiscovery = connection == 0 || switching;
        binding.discoveryControls.setVisibility(showDiscovery ? View.VISIBLE : View.GONE);
        binding.switchReceiver.setVisibility(connected ? View.VISIBLE : View.GONE);
        binding.switchReceiver.setText(switching
                ? R.string.cancel : R.string.fcast_switch_receiver);
        binding.reconnectReceiver.setVisibility(allowed && casting.canReconnect()
                ? View.VISIBLE : View.GONE);
        renderTransport(state, connected);
        binding.playHere.setVisibility(casting.isActive() ? View.VISIBLE : View.GONE);
        binding.stopCasting.setVisibility(connection != 0 ? View.VISIBLE : View.GONE);
        binding.stopCasting.setText(connection == 1
                ? R.string.fcast_cancel_connection : R.string.fcast_disconnect);
        binding.castProgress.setVisibility(busy || connection == 0 && allowed
                ? View.VISIBLE : View.GONE);
        binding.allowNetwork.setVisibility(allowed ? View.GONE : View.VISIBLE);
        binding.addAddress.setEnabled(allowed && connection != 1);
        for (int index = 0; index < binding.castDevices.getChildCount(); index++) {
            binding.castDevices.getChildAt(index).setEnabled(allowed && connection != 1);
        }
        if (connected) {
            binding.castStatus.setText(getString(casting.isPreparing()
                    ? R.string.fcast_preparing : state.active() ? R.string.fcast_connected
                    : R.string.fcast_receiver_connected,
                    state.receiver()));
        } else if (connection == 1) {
            binding.castStatus.setText(getString(R.string.fcast_connecting,
                    state.receiver()));
        } else {
            dismissAfterConnect = false;
            final String error = casting.getError() != null ? casting.getError() : discoveryError;
            binding.castStatus.setText(!allowed ? getString(R.string.fcast_local_network)
                    : error == null ? getString(R.string.fcast_searching) : error);
        }
        if (showDiscovery) {
            startDiscovery();
        } else {
            stopDiscovery();
        }
        if (isResumed() && state.active() && state.playWhenReady()) {
            binding.getRoot().postDelayed(changed, 1000);
        }
    }

    private void renderTransport(final CastState state, final boolean connected) {
        binding.receiverControls.setVisibility(state.active() ? View.VISIBLE : View.GONE);
        if (!state.active()) {
            seekSlider.invalidate();
            volumeSlider.invalidate();
            return;
        }
        binding.receiverPrevious.setEnabled(state.previous());
        binding.receiverNext.setEnabled(state.next());
        binding.receiverPlayPause.setImageResource(state.playWhenReady()
                ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
        binding.receiverPlayPause.setContentDescription(getString(state.playWhenReady()
                ? R.string.pause : R.string.play));
        binding.receiverSeek.setEnabled(state.canSeek());
        if (!seekSlider.isDragging(state)) {
            final long position = Math.max(0, state.position());
            binding.receiverSeek.setProgress(state.canSeek()
                    ? (int) Math.round(SEEK_STEPS * (double) position / state.duration()) : 0);
            renderClock(state, state.position());
        }
        binding.receiverVolumeLabel.setText(state.volumeSupported()
                ? R.string.volume : R.string.fcast_fixed_volume);
        binding.receiverVolumeLabel.setVisibility(connected ? View.VISIBLE : View.GONE);
        binding.receiverVolume.setVisibility(connected && state.volumeSupported()
                ? View.VISIBLE : View.GONE);
        binding.receiverVolume.setEnabled(connected && Double.isFinite(state.volume()));
        if (!volumeSlider.isDragging(state) && Double.isFinite(state.volume())) {
            binding.receiverVolume.setProgress((int) Math.round(state.volume() * 100));
        }
    }

    private void renderClock(final CastState state, final long position) {
        final String unknown = getString(R.string.fcast_unknown_position);
        binding.receiverClock.setText(state.live() ? getString(R.string.duration_live)
                : getString(R.string.fcast_clock,
                        position < 0 ? unknown : getTimeString(position),
                        state.duration() <= 0 ? unknown : getTimeString(state.duration())));
    }

    private final class ReceiverSlider implements SeekBar.OnSeekBarChangeListener {
        private final boolean volume;
        private boolean dragging;
        @Nullable private CastState owner;

        @SuppressLint("ClickableViewAccessibility")
        ReceiverSlider(final SeekBar bar, final boolean volume) {
            this.volume = volume;
            bar.setOnSeekBarChangeListener(this);
            bar.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    invalidate();
                }
                return false;
            });
        }

        void invalidate() {
            owner = null;
        }

        boolean isDragging(final CastState state) {
            if (owner != null && !owner.hasSameOwner(state)) {
                invalidate();
            }
            return dragging && owner != null;
        }

        @Override
        public void onStartTrackingTouch(final SeekBar bar) {
            dragging = true;
            owner = casting == null ? null : casting.snapshot();
        }

        @Override
        public void onProgressChanged(final SeekBar bar, final int progress,
                                      final boolean fromUser) {
            if (!fromUser || casting == null) {
                return;
            }
            final CastState state = casting.snapshot();
            if (!dragging) {
                send(state, progress);
            } else if (!volume && isDragging(state)) {
                renderClock(state, seekPosition(state, progress));
            }
        }

        @Override
        public void onStopTrackingTouch(final SeekBar bar) {
            final CastState state = casting == null ? null : casting.snapshot();
            final boolean commit = state != null && isDragging(state);
            dragging = false;
            invalidate();
            if (commit) {
                send(state, bar.getProgress());
            }
            render();
        }

        private void send(final CastState state, final int progress) {
            if (volume && casting != null && state.volumeSupported()) {
                casting.setVolume(progress / 100.0);
            } else if (!volume && player != null && state.canSeek()) {
                player.seekTo(seekPosition(state, progress));
            }
        }

        private long seekPosition(final CastState state, final int progress) {
            return Math.round(state.duration() * (progress / (double) SEEK_STEPS));
        }
    }

    private void showAddressDialog() {
        final DialogFcastAddressBinding address = DialogFcastAddressBinding
                .inflate(getLayoutInflater());
        addressDialog = new AlertDialog.Builder(requireContext())
                .setTitle(R.string.fcast_add_address)
                .setView(address.getRoot())
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.fcast_connect, null).create();
        addressDialog.setOnShowListener(ignored -> addressDialog
                .getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
                    if (casting == null) {
                        return;
                    }
                    final String host = address.receiverAddress.getText().toString().trim();
                    if (host.startsWith("fcast://")) {
                        dismissAfterConnect = true;
                        casting.connectUrl(host);
                    } else {
                        final int port;
                        try {
                            port = Integer.parseInt(address.receiverPort.getText().toString());
                            if (host.isEmpty() || host.contains("/") || host.contains(" ")
                                    || port < 1 || port > 65535) {
                                throw new IllegalArgumentException();
                            }
                        } catch (final IllegalArgumentException failure) {
                            address.receiverAddress.setError(
                                    getString(R.string.fcast_address_error));
                            return;
                        }
                        dismissAfterConnect = true;
                        casting.connect(host, port);
                    }
                    addressDialog.dismiss();
                    render();
                }));
        addressDialog.show();
    }
}
