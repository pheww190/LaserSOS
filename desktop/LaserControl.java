/*
 * LaserControl.java — desktop app for the ESP32 "LaserSOS" sketch.
 *
 *   javac LaserControl.java          (Java 11 or newer)
 *   java  LaserControl               opens the window
 *   java  LaserControl --test 192.168.4.1 [path]   one request, printed, then exit
 *                                                 (default path /status; try /on, /off, /sos)
 *   java  LaserControl --version     prints the build stamp
 *
 * Or run the prebuilt jar:  java -jar LaserControl.jar
 *
 * The ESP32 must be flashed with LaserSOS.ino. Join its hotspot ("LaserSOS")
 * from this computer first, then press Connect. No third-party libraries.
 */

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LaserControl extends JFrame {

    private static final long serialVersionUID = 1L;

    static final String VERSION = "LaserControl 1.0 (2026-12-17)";

    private static final Color BG = new Color(0x0e1116);
    private static final Color CARD = new Color(0x171d25);
    private static final Color LINE = new Color(0x26303c);
    private static final Color TEXT = new Color(0xeef2f6);
    private static final Color MUTED = new Color(0x8d9aa8);
    private static final Color GREEN = new Color(0x8fe0a8);
    private static final Color GREEN_BG = new Color(0x14231a);
    private static final Color RED = new Color(0xf0a0a0);
    private static final Color RED_BG = new Color(0x231414);
    private static final Color AMBER = new Color(0xffd45e);
    private static final Color AMBER_BG = new Color(0x241f10);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    private final JTextField hostField = new JTextField("192.168.4.1", 14);
    private final JLabel dot = new JLabel("\u25CF");
    private final JLabel stateLabel = new JLabel("not connected");
    private final JLabel message = new JLabel(" ");
    private final JButton sosButton = new JButton("SOS   . . .  \u2014 \u2014 \u2014  . . .");
    private final Timer poll;

    private String mode = "off";
    private boolean pollInFlight = false;

    public LaserControl() {
        super("Laser SOS \u2014 ESP32 laser control");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        getContentPane().setBackground(BG);
        setLayout(new BorderLayout());

        add(header(), BorderLayout.NORTH);
        add(buttons(), BorderLayout.CENTER);
        add(footer(), BorderLayout.SOUTH);

        // Escape is the panic stop, from anywhere in the window.
        JRootPane root = getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW)
            .put(KeyStroke.getKeyStroke("ESCAPE"), "off");
        root.getActionMap().put("off", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { send("off"); }
        });

        poll = new Timer(800, e -> pollStatus());
        poll.start();

        setSize(420, 380);
        setMinimumSize(new Dimension(380, 340));
        setLocationRelativeTo(null);
        pollStatus();
    }

    // ------------------------------------------------------------------ UI

    private JComponent header() {
        JPanel p = new JPanel(new BorderLayout(0, 2));
        p.setBackground(BG);
        p.setBorder(new EmptyBorder(16, 18, 8, 18));
        JLabel t = new JLabel("Laser SOS");
        t.setFont(new Font("SansSerif", Font.BOLD, 22));
        t.setForeground(TEXT);
        JLabel s = new JLabel("ESP32 hotspot \u00b7 control from this computer");
        s.setFont(new Font("SansSerif", Font.PLAIN, 12));
        s.setForeground(MUTED);
        p.add(t, BorderLayout.NORTH);
        p.add(s, BorderLayout.CENTER);
        return p;
    }

    private JComponent buttons() {
        JPanel grid = new JPanel(new GridLayout(2, 2, 12, 12));
        grid.setBackground(BG);
        grid.setBorder(new EmptyBorder(6, 18, 6, 18));

        JButton on = button("ON", GREEN, GREEN_BG);
        JButton off = button("OFF", RED, RED_BG);
        sosButton.setForeground(AMBER);
        sosButton.setBackground(AMBER_BG);
        sosButton.setBorder(BorderFactory.createLineBorder(new Color(0x6b5a1f), 1, true));
        sosButton.setFont(new Font("SansSerif", Font.BOLD, 14));
        sosButton.setFocusPainted(false);
        sosButton.setOpaque(true);

        on.addActionListener(e -> send("on"));
        off.addActionListener(e -> send("off"));
        sosButton.addActionListener(e -> send("sos"));

        grid.add(on);
        grid.add(off);
        grid.add(sosButton);
        grid.add(new JLabel());                 // keeps SOS on its own row
        return grid;
    }

    private JButton button(String text, Color fg, Color bg) {
        JButton b = new JButton(text);
        b.setFont(new Font("SansSerif", Font.BOLD, 20));
        b.setForeground(fg);
        b.setBackground(bg);
        b.setBorder(BorderFactory.createLineBorder(LINE, 1, true));
        b.setFocusPainted(false);
        b.setOpaque(true);
        return b;
    }

    private JComponent footer() {
        JPanel p = new JPanel(new BorderLayout(0, 8));
        p.setBackground(BG);
        p.setBorder(new EmptyBorder(8, 18, 16, 18));

        JPanel status = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        status.setBackground(CARD);
        status.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE, 1, true), new EmptyBorder(8, 10, 8, 10)));
        dot.setFont(new Font("SansSerif", Font.PLAIN, 18));
        dot.setForeground(new Color(0x3a4552));
        stateLabel.setFont(new Font("SansSerif", Font.PLAIN, 13));
        stateLabel.setForeground(TEXT);
        status.add(dot);
        status.add(stateLabel);

        JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        row.setBackground(BG);
        JLabel l = new JLabel("ESP32 address");
        l.setForeground(MUTED);
        l.setFont(new Font("SansSerif", Font.PLAIN, 12));
        hostField.setBackground(CARD);
        hostField.setForeground(TEXT);
        hostField.setCaretColor(TEXT);
        hostField.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(LINE, 1, true), new EmptyBorder(4, 6, 4, 6)));
        JButton connect = new JButton("Connect");
        connect.setBackground(CARD);
        connect.setForeground(TEXT);
        connect.setFocusPainted(false);
        connect.setBorder(BorderFactory.createLineBorder(LINE, 1, true));
        connect.addActionListener(e -> pollStatus());
        row.add(l);
        row.add(hostField);
        row.add(connect);

        message.setForeground(MUTED);
        message.setFont(new Font("SansSerif", Font.PLAIN, 11));

        JPanel south = new JPanel(new BorderLayout(0, 4));
        south.setBackground(BG);
        south.add(row, BorderLayout.NORTH);
        south.add(message, BorderLayout.SOUTH);

        p.add(status, BorderLayout.NORTH);
        p.add(south, BorderLayout.CENTER);
        return p;
    }

    // --------------------------------------------------------------- network

    private String base() {
        String h = hostField.getText().trim();
        if (h.isEmpty()) return null;
        if (!h.startsWith("http://") && !h.startsWith("https://")) h = "http://" + h;
        while (h.endsWith("/")) h = h.substring(0, h.length() - 1);
        return h;
    }

    private HttpRequest request(String path) {
        String b = base();
        if (b == null) return null;
        return HttpRequest.newBuilder(URI.create(b + path))
                .timeout(Duration.ofSeconds(3))
                .header("Accept", "application/json")
                .GET().build();
    }

    private void send(String command) {
        HttpRequest req = request("/" + command);
        if (req == null) { show("Enter the ESP32 address first.", MUTED); return; }
        show("sending " + command + "\u2026", MUTED);
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(r -> SwingUtilities.invokeLater(() -> {
                if (r.statusCode() == 200) apply(r.body());
                else show("ESP32 replied " + r.statusCode(), RED);
            }))
            .exceptionally(ex -> {
                SwingUtilities.invokeLater(() -> show(explain(ex), RED));
                return null;
            });
    }

    private void pollStatus() {
        if (pollInFlight) return;                    // never stack requests on a slow board
        HttpRequest req = request("/status");
        if (req == null) { show("Enter the ESP32 address first.", MUTED); return; }
        pollInFlight = true;
        http.sendAsync(req, HttpResponse.BodyHandlers.ofString())
            .thenAccept(r -> SwingUtilities.invokeLater(() -> {
                pollInFlight = false;
                if (r.statusCode() == 200) { apply(r.body()); show("connected", MUTED); }
                else show("ESP32 replied " + r.statusCode(), RED);
            }))
            .exceptionally(ex -> {
                SwingUtilities.invokeLater(() -> {
                    pollInFlight = false;
                    dot.setForeground(new Color(0x3a4552));
                    stateLabel.setText("no connection");
                    show(explain(ex), RED);
                });
                return null;
            });
    }

    /** A sentence a person can act on, read from anywhere in the cause chain. */
    private static String explain(Throwable ex) {
        Throwable c = ex, deepest = ex;
        boolean refused = false, timeout = false, unknownHost = false;
        while (c != null) {
            if (c instanceof java.net.ConnectException) refused = true;
            if (c instanceof java.net.http.HttpTimeoutException || c instanceof java.net.SocketTimeoutException) timeout = true;
            if (c instanceof java.net.UnknownHostException
                    || c instanceof java.nio.channels.UnresolvedAddressException) unknownHost = true;
            deepest = c;
            c = c.getCause();
        }
        if (unknownHost) return "cannot find that address \u2014 check the IP";
        if (timeout) return "timed out \u2014 wrong address, or the board is busy";
        if (refused) return "no answer from that address \u2014 is the ESP32 powered, and is this computer on the LaserSOS Wi-Fi?";
        String m = deepest.getMessage();
        return deepest.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }

    // ---------------------------------------------------------------- state

    private static final Pattern MODE = Pattern.compile("\"mode\"\\s*:\\s*\"(\\w+)\"");
    private static final Pattern LASER = Pattern.compile("\"laser\"\\s*:\\s*(true|false)");

    private void apply(String json) {
        Matcher m = MODE.matcher(json);
        if (m.find()) mode = m.group(1).toLowerCase();
        boolean on = false;
        Matcher l = LASER.matcher(json);
        if (l.find()) on = Boolean.parseBoolean(l.group(1));

        dot.setForeground(on ? new Color(0xff3b30) : new Color(0x3a4552));
        stateLabel.setText("Mode " + mode.toUpperCase() + " \u00b7 laser " + (on ? "ON" : "OFF"));
        sosButton.setBackground("sos".equals(mode) ? new Color(0x3a3115) : AMBER_BG);
    }

    private void show(String text, Color colour) {
        message.setText(text);
        message.setForeground(colour);
    }

    // ----------------------------------------------------------------- main

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && ("--version".equals(args[0]) || "-v".equals(args[0]))) {
            System.out.println(VERSION);
            return;
        }
        if (args.length > 0 && "--test".equals(args[0])) {
            String host = args.length > 1 ? args[1] : "192.168.4.1";
            String path = args.length > 2 ? args[2] : "/status";
            if (!path.startsWith("/")) path = "/" + path;
            if (!host.startsWith("http")) host = "http://" + host;
            HttpClient c = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
            HttpRequest r = HttpRequest.newBuilder(URI.create(host + path))
                    .timeout(Duration.ofSeconds(4)).GET().build();
            try {
                HttpResponse<String> res = c.send(r, HttpResponse.BodyHandlers.ofString());
                System.out.println("HTTP " + res.statusCode() + "  " + res.body());
                System.exit(res.statusCode() == 200 ? 0 : 1);
            } catch (Exception e) {
                System.out.println("FAILED: " + explain(e));
                System.exit(2);
            }
        }
        SwingUtilities.invokeLater(() -> new LaserControl().setVisible(true));
    }
}
