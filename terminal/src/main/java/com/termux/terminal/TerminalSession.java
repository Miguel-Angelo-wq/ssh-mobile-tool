package com.termux.terminal;

import android.annotation.SuppressLint;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A terminal session: a {@link TerminalEmulator} coupled to a {@link TerminalTransport}.
 * <p>
 * sshtool modification of the Termux class: instead of forking a local process on a pty, the bytes go
 * through a transport (an SSH channel). When the size is first known ({@link #updateSize}), the emulator
 * is created and the transport is started on background threads. All emulation and callbacks happen on
 * the main thread.
 */
public final class TerminalSession extends TerminalOutput {

    /** Notified about sshtool-specific events. */
    public interface Listener {
        void onShellPidReported(TerminalSession session, String pid);
    }

    private static final int MSG_NEW_INPUT = 1;
    private static final int MSG_CLOSED = 4;

    public final String mHandle = UUID.randomUUID().toString();

    TerminalEmulator mEmulator;

    final ByteQueue mProcessToTerminalIOQueue = new ByteQueue(64 * 1024);
    final ByteQueue mTerminalToProcessIOQueue = new ByteQueue(4096);
    private final byte[] mUtf8InputBuffer = new byte[5];

    TerminalSessionClient mClient;
    private Listener mListener;

    private final TerminalTransport mTransport;
    private final Integer mTranscriptRows;

    private volatile boolean mRunning = true;
    private boolean mStarted = false;

    /** Set by the application for user identification of session, not by terminal. */
    public String mSessionName;

    final Handler mMainThreadHandler = new MainThreadHandler();

    private static final String LOG_TAG = "TerminalSession";

    public TerminalSession(TerminalTransport transport, Integer transcriptRows, TerminalSessionClient client) {
        this.mTransport = transport;
        this.mTranscriptRows = transcriptRows;
        this.mClient = client;
    }

    public void setListener(Listener listener) {
        mListener = listener;
    }

    public void updateTerminalSessionClient(TerminalSessionClient client) {
        mClient = client;
        if (mEmulator != null) mEmulator.updateTerminalSessionClient(client);
    }

    /** Inform the remote pty of the new size and reflow or initialize the emulator. */
    public void updateSize(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        if (mEmulator == null) {
            initializeEmulator(columns, rows, cellWidthPixels, cellHeightPixels);
        } else {
            mEmulator.resize(columns, rows, cellWidthPixels, cellHeightPixels);
            if (mRunning) {
                final int w = columns * cellWidthPixels, h = rows * cellHeightPixels;
                new Thread(() -> mTransport.resize(columns, rows, w, h), "TermResize").start();
            }
        }
    }

    public String getTitle() {
        return (mEmulator == null) ? null : mEmulator.getTitle();
    }

    public void initializeEmulator(int columns, int rows, int cellWidthPixels, int cellHeightPixels) {
        mEmulator = new TerminalEmulator(this, columns, rows, cellWidthPixels, cellHeightPixels, mTranscriptRows, mClient);
        if (mStarted) return;
        mStarted = true;

        final int w = columns * cellWidthPixels, h = rows * cellHeightPixels;
        new Thread("TermTransportReader") {
            @Override
            public void run() {
                String message = null;
                try {
                    mTransport.start(columns, rows, w, h, new TerminalTransport.Sink() {
                        @Override
                        public boolean onData(byte[] data, int offset, int count) {
                            if (!mProcessToTerminalIOQueue.write(data, offset, count)) return false;
                            mMainThreadHandler.sendEmptyMessage(MSG_NEW_INPUT);
                            return true;
                        }

                        @Override
                        public void onClosed(String msg) {
                            // reported below once start() returns
                        }
                    });
                } catch (Exception e) {
                    message = e.getMessage() != null ? e.getMessage() : e.toString();
                }
                mMainThreadHandler.sendMessage(mMainThreadHandler.obtainMessage(MSG_CLOSED, message));
            }
        }.start();

        new Thread("TermTransportWriter") {
            @Override
            public void run() {
                final byte[] buffer = new byte[4096];
                try {
                    while (true) {
                        int bytesToWrite = mTerminalToProcessIOQueue.read(buffer, true);
                        if (bytesToWrite == -1) return;
                        mTransport.send(buffer, 0, bytesToWrite);
                    }
                } catch (Exception e) {
                    Logger.logWarn(mClient, LOG_TAG, "write failed: " + e);
                }
            }
        }.start();
    }

    /** Write data to the remote side. */
    @Override
    public void write(byte[] data, int offset, int count) {
        if (mRunning) mTerminalToProcessIOQueue.write(data, offset, count);
    }

    /** Write the Unicode code point to the terminal encoded in UTF-8. */
    public void writeCodePoint(boolean prependEscape, int codePoint) {
        if (codePoint > 1114111 || (codePoint >= 0xD800 && codePoint <= 0xDFFF)) {
            throw new IllegalArgumentException("Invalid code point: " + codePoint);
        }

        int bufferPosition = 0;
        if (prependEscape) mUtf8InputBuffer[bufferPosition++] = 27;

        if (codePoint <= 0b1111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) codePoint;
        } else if (codePoint <= 0b11111111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11000000 | (codePoint >> 6));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else if (codePoint <= 0b1111111111111111) {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11100000 | (codePoint >> 12));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        } else {
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b11110000 | (codePoint >> 18));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 12) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | ((codePoint >> 6) & 0b111111));
            mUtf8InputBuffer[bufferPosition++] = (byte) (0b10000000 | (codePoint & 0b111111));
        }
        write(mUtf8InputBuffer, 0, bufferPosition);
    }

    public TerminalEmulator getEmulator() {
        return mEmulator;
    }

    protected void notifyScreenUpdate() {
        mClient.onTextChanged(this);
    }

    public void reset() {
        mEmulator.reset();
        notifyScreenUpdate();
    }

    /** Close the transport. */
    public void finishIfRunning() {
        if (mRunning) new Thread(mTransport::close, "TermClose").start();
    }

    private void cleanupResources() {
        synchronized (this) {
            mRunning = false;
        }
        mTerminalToProcessIOQueue.close();
        mProcessToTerminalIOQueue.close();
    }

    @Override
    public void titleChanged(String oldTitle, String newTitle) {
        mClient.onTitleChanged(this);
    }

    public synchronized boolean isRunning() {
        return mRunning;
    }

    @Override
    public void onCopyTextToClipboard(String text) {
        mClient.onCopyTextToClipboard(this, text);
    }

    @Override
    public void onPasteTextFromClipboard() {
        mClient.onPasteTextFromClipboard(this);
    }

    @Override
    public void onBell() {
        mClient.onBell(this);
    }

    @Override
    public void onColorsChanged() {
        mClient.onColorsChanged(this);
    }

    @Override
    public void onShellPidReported(String pid) {
        if (mListener != null) mListener.onShellPidReported(this, pid);
    }

    @SuppressLint("HandlerLeak")
    class MainThreadHandler extends Handler {

        final byte[] mReceiveBuffer = new byte[64 * 1024];

        MainThreadHandler() {
            super(Looper.getMainLooper());
        }

        @Override
        public void handleMessage(Message msg) {
            int bytesRead;
            // Drain everything queued so far (the reader may have posted several messages).
            while ((bytesRead = mProcessToTerminalIOQueue.read(mReceiveBuffer, false)) > 0) {
                mEmulator.append(mReceiveBuffer, bytesRead);
            }
            notifyScreenUpdate();

            if (msg.what == MSG_CLOSED && mRunning) {
                cleanupResources();
                String text = "\r\n[Disconnected" + (msg.obj != null ? ": " + msg.obj : "") + "]\r\n";
                byte[] bytesToWrite = text.getBytes(StandardCharsets.UTF_8);
                mEmulator.append(bytesToWrite, bytesToWrite.length);
                notifyScreenUpdate();
                mClient.onSessionFinished(TerminalSession.this);
            }
        }
    }
}
