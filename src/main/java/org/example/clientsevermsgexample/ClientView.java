package org.example.clientsevermsgexample;

import javafx.application.Platform;
import javafx.fxml.FXML;
import javafx.fxml.Initializable;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.AnchorPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.util.ResourceBundle;

/**
 * Chat window for a joining user ("User 1"): it connects to the host window
 * over localhost and keeps a reader thread open, so messages arrive as soon as
 * they are sent instead of only after a request/response round trip.
 */
public class ClientView implements Initializable {

    private static final int CONNECT_ATTEMPTS = 30;
    private static final long RETRY_DELAY_MS = 1000;

    private static final String OUTGOING_STYLE =
            "-fx-background-color: #2f73d8; -fx-text-fill: white; "
                    + "-fx-padding: 6 10 6 10; -fx-background-radius: 12;";
    private static final String INCOMING_STYLE =
            "-fx-background-color: #e6e6e6; -fx-text-fill: #1a1a1a; "
                    + "-fx-padding: 6 10 6 10; -fx-background-radius: 12;";
    private static final String SYSTEM_STYLE =
            "-fx-text-fill: #777777; -fx-font-size: 11; -fx-font-style: italic;";

    @FXML
    private AnchorPane ap_main;

    @FXML
    private Button button_send;

    @FXML
    private TextField tf_message;

    @FXML
    private ScrollPane sp_main;

    @FXML
    private VBox vbox_messages;

    private Socket socket;
    private DataInputStream in;
    private DataOutputStream out;

    private String displayName = "User 1";
    private volatile boolean connected;
    private volatile boolean shuttingDown;

    @Override
    public void initialize(URL location, ResourceBundle resources) {
        vbox_messages.setSpacing(6);
        vbox_messages.setPadding(new Insets(8));
        // Keep the newest message in view.
        vbox_messages.heightProperty().addListener((obs, oldV, newV) -> sp_main.setVvalue(1.0));

        tf_message.setPromptText("Type a message and press Enter");
        tf_message.setOnAction(event -> send());
        button_send.setOnAction(event -> send());
    }

    /** Connects to the host window under the given name. Called by {@link MainController}. */
    public void start(String displayName) {
        this.displayName = displayName;
        Thread worker = new Thread(this::connectAndListen, "chat-client-" + displayName);
        worker.setDaemon(true);
        worker.start();
    }

    private void connectAndListen() {
        for (int attempt = 1; attempt <= CONNECT_ATTEMPTS && !shuttingDown; attempt++) {
            try {
                // Loopback address on purpose: localhost traffic only.
                socket = new Socket(InetAddress.getLoopbackAddress(), ServerView.CHAT_PORT);
                in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
                out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));

                out.writeUTF(displayName);   // handshake: tell the host who we are
                out.flush();
                connected = true;

                showSystem("Connected to " + ServerView.DISPLAY_NAME
                        + " on localhost:" + ServerView.CHAT_PORT);
                listen();
                return;
            } catch (IOException e) {
                if (attempt == 1) {
                    showSystem("No chat host yet - start the User 2 window. Retrying...");
                }
                try {
                    Thread.sleep(RETRY_DELAY_MS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        if (!connected && !shuttingDown) {
            showSystem("Could not reach localhost:" + ServerView.CHAT_PORT
                    + ". Open the User 2 window first, then reopen this one.");
        }
    }

    /** Blocks on the socket, showing each message the moment it arrives. */
    private void listen() {
        try {
            while (true) {
                String frame = in.readUTF();
                int split = frame.indexOf(ServerView.SEPARATOR);
                String sender = split < 0 ? "Unknown" : frame.substring(0, split);
                String text = split < 0 ? frame : frame.substring(split + 1);

                if (sender.equals("System")) {
                    showSystem(text);
                } else {
                    showIncoming(sender, text);
                }
            }
        } catch (EOFException | SocketException e) {
            if (!shuttingDown) {
                showSystem("The chat host closed the connection.");
            }
        } catch (IOException e) {
            if (!shuttingDown) {
                showSystem("Connection error: " + e.getMessage());
            }
        } finally {
            connected = false;
        }
    }

    /** Sends whatever is in the text field to the host. */
    private void send() {
        String text = tf_message.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        if (!connected) {
            showSystem("Not connected yet - message not sent.");
            return;
        }
        try {
            out.writeUTF(text);
            out.flush();
            tf_message.clear();
            showOutgoing(text);
        } catch (IOException e) {
            showSystem("Could not send: " + e.getMessage());
        }
    }

    /** Closes the connection; called when the window is closed. */
    public void shutdown() {
        shuttingDown = true;
        connected = false;
        try {
            if (socket != null) {
                socket.close();
            }
        } catch (IOException ignored) {
            // Nothing useful to do while closing.
        }
    }

    // ----- UI helpers (always hop onto the JavaFX thread) -----

    private void showOutgoing(String text) {
        addBubble(displayName + ": " + text, Pos.CENTER_RIGHT, OUTGOING_STYLE);
    }

    private void showIncoming(String sender, String text) {
        addBubble(sender + ": " + text, Pos.CENTER_LEFT, INCOMING_STYLE);
    }

    private void showSystem(String text) {
        addBubble(text, Pos.CENTER, SYSTEM_STYLE);
    }

    private void addBubble(String text, Pos alignment, String style) {
        Platform.runLater(() -> {
            Label label = new Label(text);
            label.setWrapText(true);
            label.setMaxWidth(300);
            label.setStyle(style);

            HBox row = new HBox(label);
            row.setAlignment(alignment);
            vbox_messages.getChildren().add(row);
        });
    }
}
