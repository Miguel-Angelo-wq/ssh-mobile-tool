package com.termux.terminal;

/**
 * sshtool: the byte pipe behind a {@link TerminalSession} (an SSH shell channel instead of a local pty).
 * All methods are called from background threads owned by the session, except {@link #resize}.
 */
public interface TerminalTransport {

    /** Receives what the remote side prints. */
    interface Sink {
        /** Returns false when the session is closed and no more data is wanted. */
        boolean onData(byte[] data, int offset, int count);
        /** The remote side closed the stream; {@code message} may be null. */
        void onClosed(String message);
    }

    /** Opens the channel with the initial terminal size and starts calling {@code sink}. Blocks until done. */
    void start(int columns, int rows, int widthPixels, int heightPixels, Sink sink) throws Exception;

    /** Sends user input. */
    void send(byte[] data, int offset, int count) throws Exception;

    /** Informs the remote pty of a new size. */
    void resize(int columns, int rows, int widthPixels, int heightPixels);

    /** Closes the channel; {@link Sink#onClosed} will follow. */
    void close();
}
