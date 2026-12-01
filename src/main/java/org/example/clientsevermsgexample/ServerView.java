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
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.URL;
import java.util.List;
import java.util.ResourceBundle;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Chat window for "User 2": it hosts the chat by listening on a loopback
 * (localhost-only) socket. Every connected client gets its own reader thread,
 * and messages are broadcast to everyone else, so the chat is real-time in
 * both directions.
 */
public class ServerView implements Initializable {

    /** Port used by the chat (separate from the port-test demo on 6666). */
    public static final int CHAT_PORT = 5555;

    /** Separates the sender's name from the message text on the wire. */
    public static final String SEPARATOR = "\u0001";

    /** Name shown for the host of the chat. */
    public static final String DISPLAY_NAME = "User 2";

    private static final String SYSTEM_NAME = "System";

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

    private ServerSocket serverSocket;
    private final List<ClientHandler> clients = new CopyOnWriteArrayList<>();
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

    /** Starts listening for clients. Called by {@link MainController}. */
    public void start() {
        Thread accepter = new Thread(this::runServer, "chat-server-accept");
        accepter.setDaemon(true);
        accepter.start();
    }

    private void runServer() {
        try {
            // Bound to the loopback address on purpose: localhost traffic only.
            serverSocket = new ServerSocket(CHAT_PORT, 50, InetAddress.getLoopbackAddress());
            showSystem("Listening on localhost:" + CHAT_PORT + " - waiting for someone to join...");

            while (!serverSocket.isClosed()) {
                Socket socket = serverSocket.accept();
                ClientHandler handler = new ClientHandler(socket);
                clients.add(handler);
                handler.start();
            }
        } catch (IOException e) {
            if (!shuttingDown) {
                showSystem("Server error: " + e.getMessage());
            }
        }
    }

    /** Sends whatever is in the text field to every connected client. */
    private void send() {
        String text = tf_message.getText().trim();
        if (text.isEmpty()) {
            return;
        }
        if (clients.isEmpty()) {
            showSystem("Nobody is connected yet - open a User 1 window first.");
            return;
        }
        tf_message.clear();
        showOutgoing(text);
        broadcast(DISPLAY_NAME, text, null);
    }

    /** Delivers a message to every client except {@code origin}. */
    private void broadcast(String sender, String text, ClientHandler origin) {
        for (ClientHandler client : clients) {
            if (client != origin) {
                client.sendMessage(sender, text);
            }
        }
    }

    /** Closes every connection; called when the window is closed. */
    public void shutdown() {
        shuttingDown = true;
        for (ClientHandler client : clients) {
            client.close();
        }
        clients.clear();
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
            // Nothing useful to do while closing.
        }
    }

    // ----- one thread per connected client -----

    private final class ClientHandler {

        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        private String name = "A client";
        private boolean joined;

        ClientHandler(Socket socket) throws IOException {
            this.socket = socket;
            this.in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            this.out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        }

        void start() {
            Thread listener = new Thread(this::listen, "chat-server-client");
            listener.setDaemon(true);
            listener.start();
        }

        private void listen() {
            try {
                name = in.readUTF();        // first message is the client's display name
                joined = true;
                showSystem(name + " joined the chat");
                broadcast(SYSTEM_NAME, name + " joined the chat", this);

                while (true) {
                    String text = in.readUTF();
                    showIncoming(name, text);
                    broadcast(name, text, this);   // relay to the other clients
                }
            } catch (EOFException | SocketException e) {
                // The other side closed the connection: normal end of a chat.
            } catch (IOException e) {
                if (!shuttingDown) {
                    showSystem("Connection error with " + name + ": " + e.getMessage());
                }
            } finally {
                clients.remove(this);
                close();
                if (joined && !shuttingDown) {
                    showSystem(name + " left the chat");
                    broadcast(SYSTEM_NAME, name + " left the chat", this);
                }
            }
        }

        void sendMessage(String sender, String text) {
            try {
                out.writeUTF(sender + SEPARATOR + text);
                out.flush();
            } catch (IOException e) {
                if (!shuttingDown) {
                    showSystem("Could not send to " + name + ": " + e.getMessage());
                }
            }
        }

        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // Nothing useful to do while closing.
            }
        }
    }

    // ----- UI helpers (always hop onto the JavaFX thread) -----

    private void showOutgoing(String text) {
        addBubble(DISPLAY_NAME + ": " + text, Pos.CENTER_RIGHT, OUTGOING_STYLE);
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
