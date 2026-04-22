

import java.awt.*;
import java.awt.event.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.*;
import java.util.stream.Collectors;
import javax.crypto.*;
import javax.crypto.spec.*;
import javax.swing.*;
import javax.swing.Timer;
import javax.swing.border.EmptyBorder;

// ─────────────────────────────────────────────────────────────────────────────
//  ENTRY POINT
// ─────────────────────────────────────────────────────────────────────────────
public class SecureChatMultiDevice {
    public static void main(String[] args) throws Exception {
        // Headless server mode: java -jar SecureChatMultiDevice.jar --server
        // Railway sets PORT environment variable automatically.
        if (args.length > 0 && args[0].equals("--server")) {
            String portEnv = System.getenv("PORT");
            int port = (portEnv != null && !portEnv.isBlank())
                ? Integer.parseInt(portEnv.trim()) : 9876;
            System.out.println("=== SecureChat Server ===");
            System.out.println("Port : " + port);
            System.out.println("Data : " + System.getProperty("user.home") + "/.securechat/data");
            ChatServer srv = new ChatServer(port);
            srv.start();
            System.out.println("Server started. Waiting for connections...");
            Thread.currentThread().join(); // block forever
            return;
        }
        // Desktop GUI mode (LAN use)
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); }
        catch (Exception ignored) {}
        SwingUtilities.invokeLater(ModeSelectionWindow::new);
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  MODE SELECTION  – shown on every launch
// ─────────────────────────────────────────────────────────────────────────────
class ModeSelectionWindow extends JFrame {

    private static final int DEFAULT_PORT = 9_876;
    private Components.StyledTextField hostField;
    private Components.StyledTextField portField;
    private JLabel statusLabel;

    ModeSelectionWindow() {
        AppTheme.applyGlobalDefaults();
        setTitle("SecureChat – Choose Mode");
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(460, 420);
        setResizable(false);
        setLocationRelativeTo(null);
        initUI();
        setVisible(true);
    }

    private void initUI() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBackground(AppTheme.BG_DARK);
        root.setBorder(new EmptyBorder(36, 44, 28, 44));

        // ── logo ──
        JLabel title = centeredLabel("SecureChat", new Font("Segoe UI", Font.BOLD, 28), AppTheme.TEXT_PRIMARY);
        JLabel sub   = centeredLabel("End-to-end encrypted  ·  Multi-device", AppTheme.FONT_SMALL, AppTheme.TEXT_MUTED);
        root.add(title);
        root.add(Box.createVerticalStrut(4));
        root.add(sub);
        root.add(Box.createVerticalStrut(30));

        // ── host / port row ──
        JLabel netTitle = centeredLabel("Network Settings", new Font("Segoe UI", Font.BOLD, 13), AppTheme.TEXT_SECONDARY);
        root.add(netTitle);
        root.add(Box.createVerticalStrut(10));

        JPanel row = new JPanel(new GridLayout(1, 2, 10, 0));
        row.setOpaque(false);
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE, AppTheme.INPUT_HEIGHT));

        hostField = new Components.StyledTextField("Server IP  (e.g. 192.168.1.5)");
        hostField.setText("localhost");
        portField = new Components.StyledTextField("Port");
        portField.setText(String.valueOf(DEFAULT_PORT));
        row.add(hostField);
        row.add(portField);
        root.add(row);
        root.add(Box.createVerticalStrut(22));

        // ── buttons ──
        Components.PrimaryButton serverBtn = new Components.PrimaryButton(
                "▶  Host Server  (this device)", AppTheme.BG_MESSAGE_ME, AppTheme.ACCENT_BRIGHT);
        serverBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        serverBtn.setAlignmentX(CENTER_ALIGNMENT);
        serverBtn.addActionListener(e -> startServer());

        root.add(serverBtn);
        root.add(Box.createVerticalStrut(10));

        Components.PrimaryButton clientBtn = new Components.PrimaryButton(
                "⟶  Connect to Server", new Color(0x22, 0x22, 0x30), new Color(0x30, 0x30, 0x44));
        clientBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE, 46));
        clientBtn.setAlignmentX(CENTER_ALIGNMENT);
        clientBtn.addActionListener(e -> connectClient());

        root.add(clientBtn);
        root.add(Box.createVerticalStrut(16));

        statusLabel = new JLabel(" ", SwingConstants.CENTER);
        statusLabel.setFont(AppTheme.FONT_SMALL);
        statusLabel.setForeground(AppTheme.TEXT_MUTED);
        statusLabel.setAlignmentX(CENTER_ALIGNMENT);
        root.add(statusLabel);

        // ── tip ──
        root.add(Box.createVerticalStrut(18));
        JLabel tip = centeredLabel("Tip: run this jar on one PC as Server; all other devices connect to its IP.",
                new Font("Segoe UI", Font.ITALIC, 11), AppTheme.TEXT_MUTED);
        root.add(tip);

        setContentPane(root);
    }

    private void startServer() {
        int port = parsePort();
        if (port < 0) return;
        setStatus("Starting server on port " + port + " …", AppTheme.TEXT_MUTED);

        SwingWorker<ChatServer, Void> w = new SwingWorker<>() {
            protected ChatServer doInBackground() throws Exception {
                ChatServer srv = new ChatServer(port);
                srv.start();
                return srv;
            }
            protected void done() {
                try {
                    ChatServer srv = get();
                    // server device also acts as a local client
                    NetworkLayer.getInstance().connectLocal(srv);
                    setStatus("Server running  ·  LAN IP: " + getLocalIP(), AppTheme.SUCCESS);
                    dispose();
                    SwingUtilities.invokeLater(LoginWindow::new);
                } catch (Exception ex) {
                    setStatus("Failed to start: " + ex.getMessage(), AppTheme.ERROR);
                }
            }
        };
        w.execute();
    }

    private void connectClient() {
        String host = hostField.getText().trim();
        int port    = parsePort();
        if (host.isEmpty()) { setStatus("Enter a server IP address.", AppTheme.ERROR); return; }
        if (port < 0)       return;
        setStatus("Connecting to " + host + ":" + port + " …", AppTheme.TEXT_MUTED);

        SwingWorker<Void, Void> w = new SwingWorker<>() {
            protected Void doInBackground() throws Exception {
                NetworkLayer.getInstance().connectToServer(host, port);
                return null;
            }
            protected void done() {
                try {
                    get();
                    setStatus("Connected!", AppTheme.SUCCESS);
                    dispose();
                    SwingUtilities.invokeLater(LoginWindow::new);
                } catch (Exception ex) {
                    setStatus("Connection failed: " + ex.getMessage(), AppTheme.ERROR);
                }
            }
        };
        w.execute();
    }

    private int parsePort() {
        try {
            int p = Integer.parseInt(portField.getText().trim());
            if (p < 1 || p > 65535) throw new NumberFormatException();
            return p;
        } catch (NumberFormatException e) {
            setStatus("Invalid port (1–65535).", AppTheme.ERROR);
            return -1;
        }
    }

    private void setStatus(String msg, Color color) {
        SwingUtilities.invokeLater(() -> { statusLabel.setText(msg); statusLabel.setForeground(color); });
    }

    private static JLabel centeredLabel(String text, Font font, Color color) {
        JLabel l = new JLabel(text, SwingConstants.CENTER);
        l.setFont(font);
        l.setForeground(color);
        l.setAlignmentX(CENTER_ALIGNMENT);
        return l;
    }

    private static String getLocalIP() {
        try (DatagramSocket s = new DatagramSocket()) {
            s.connect(InetAddress.getByName("8.8.8.8"), 80);
            return s.getLocalAddress().getHostAddress();
        } catch (Exception e) { return "unknown"; }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  CHAT SERVER  – runs in a background thread on the hosting device
// ─────────────────────────────────────────────────────────────────────────────
class ChatServer {
    private final int port;
    private final DataStore db = DataStore.getInstance();
    private volatile boolean running = false;
    private ServerSocket serverSocket;

    ChatServer(int port) { this.port = port; }

    void start() throws IOException {
        serverSocket = new ServerSocket(port, 50, InetAddress.getByName("0.0.0.0"));
        running = true;
        Thread t = new Thread(this::acceptLoop, "chat-server-accept");
        t.setDaemon(true);
        t.start();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket sock = serverSocket.accept();
                Thread ct = new Thread(() -> handleClient(sock), "chat-client-" + sock.getRemoteSocketAddress());
                ct.setDaemon(true);
                ct.start();
            } catch (IOException e) {
                if (running) System.err.println("[Server] accept error: " + e.getMessage());
            }
        }
    }

    /** One thread per connected client. Reads newline-delimited JSON requests, writes JSON responses. */
    private void handleClient(Socket sock) {
        try (sock;
             BufferedReader in  = new BufferedReader(new InputStreamReader(sock.getInputStream(),  StandardCharsets.UTF_8));
             PrintWriter    out = new PrintWriter(new OutputStreamWriter(sock.getOutputStream(), StandardCharsets.UTF_8), true)) {

            String line;
            while ((line = in.readLine()) != null) {
                String response = dispatch(line.trim());
                out.println(response);
            }
        } catch (IOException e) {
            // client disconnected
        }
    }

    /**
     * Public entry point used by NetworkLayer when running as a local server
     * (same JVM – no TCP round-trip needed).
     */
    public String dispatchPublic(String requestJson) { return dispatch(requestJson); }

    /**
     * Dispatch a JSON request of the form:
     *   {"action":"readAll","col":"users"}
     * Returns a JSON response:
     *   {"ok":true,"data":[...]}  or  {"ok":false,"error":"..."}
     */
    @SuppressWarnings("unchecked")
    private String dispatch(String requestJson) {
        try {
            Map<String, Object> req = DataStore.parseJsonObject(requestJson);
            String action = DataStore.toStr(req.get("action"));
            String col    = DataStore.toStr(req.get("col"));

            switch (action) {
                case "readAll": {
                    List<Map<String, Object>> rows = db.readAll(col);
                    return ok(DataStore.serializeArray(rows));
                }
                case "find": {
                    // "filter" is a map of {field -> value} – all must match
                    Map<String, Object> filter = (Map<String, Object>) req.getOrDefault("filter", Collections.emptyMap());
                    List<Map<String, Object>> rows = db.find(col, r -> matchesFilter(r, filter));
                    return ok(DataStore.serializeArray(rows));
                }
                case "findFirst": {
                    Map<String, Object> filter = (Map<String, Object>) req.getOrDefault("filter", Collections.emptyMap());
                    Optional<Map<String, Object>> opt = db.findFirst(col, r -> matchesFilter(r, filter));
                    if (opt.isPresent()) return ok(DataStore.serializeObject(opt.get()));
                    return ok("null");
                }
                case "insert": {
                    Map<String, Object> record = (Map<String, Object>) req.get("record");
                    Map<String, Object> inserted = db.insert(col, record);
                    return ok(DataStore.serializeObject(inserted));
                }
                case "update": {
                    Map<String, Object> filter  = (Map<String, Object>) req.getOrDefault("filter",  Collections.emptyMap());
                    Map<String, Object> updates = (Map<String, Object>) req.getOrDefault("updates", Collections.emptyMap());
                    int count = db.update(col, r -> matchesFilter(r, filter), r -> r.putAll(updates));
                    return ok(String.valueOf(count));
                }
                default:
                    return err("Unknown action: " + action);
            }
        } catch (Exception e) {
            return err(e.getMessage());
        }
    }

    private static boolean matchesFilter(Map<String, Object> row, Map<String, Object> filter) {
        for (Map.Entry<String, Object> e : filter.entrySet()) {
            Object rv = row.get(e.getKey());
            Object fv = e.getValue();
            if (!String.valueOf(rv).equals(String.valueOf(fv))) return false;
        }
        return true;
    }

    private static String ok(String dataJson) {
        return "{\"ok\":true,\"data\":" + dataJson + "}";
    }
    private static String err(String msg) {
        return "{\"ok\":false,\"error\":\"" + escJson(msg) + "\"}";
    }
    private static String escJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n");
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  NETWORK LAYER  – singleton; either talks to embedded server or remote server
// ─────────────────────────────────────────────────────────────────────────────
class NetworkLayer {
    private static NetworkLayer instance;
    private Socket socket;
    private BufferedReader in;
    private PrintWriter    out;
    private final Object ioLock = new Object();

    // When running as server, we bypass the network and call the DB directly.
    private ChatServer localServer;
    private boolean isLocal = false;

    private NetworkLayer() {}

    public static synchronized NetworkLayer getInstance() {
        if (instance == null) instance = new NetworkLayer();
        return instance;
    }

    /** Server mode: bypass TCP, call DB directly via the server's dispatch. */
    void connectLocal(ChatServer server) {
        this.localServer = server;
        this.isLocal     = true;
    }

    /** Client mode: open a TCP connection. */
    void connectToServer(String host, int port) throws IOException {
        socket = new Socket(host, port);
        socket.setKeepAlive(true);
        in  = new BufferedReader(new InputStreamReader(socket.getInputStream(),  StandardCharsets.UTF_8));
        out = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
        isLocal = false;
    }

    public boolean isConnected() {
        return isLocal || (socket != null && socket.isConnected() && !socket.isClosed());
    }

    /** Send one-line JSON request, receive one-line JSON response. Thread-safe. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> send(String requestJson) throws Exception {
        if (isLocal) {
            // Route directly through the server's dispatcher (same JVM, no TCP)
            String resp = localServer.dispatchPublic(requestJson);
            return parseResponse(resp);
        }
        synchronized (ioLock) {
            out.println(requestJson);
            String resp = in.readLine();
            if (resp == null) throw new IOException("Server disconnected.");
            return parseResponse(resp);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseResponse(String json) throws Exception {
        Map<String, Object> resp = DataStore.parseJsonObject(json);
        if (!DataStore.toBool(resp.get("ok"))) {
            throw new Exception(DataStore.toStr(resp.get("error")));
        }
        return resp;
    }

    // ── Convenience helpers ──────────────────────────────────────────────────

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> readAll(String col) throws Exception {
        String req = buildReq("readAll", col, null, null, null);
        Map<String, Object> resp = send(req);
        Object data = resp.get("data");
        if (data instanceof List) return (List<Map<String, Object>>) data;
        return DataStore.parseJsonArray(DataStore.toStr(data));
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> find(String col, Map<String, Object> filter) throws Exception {
        String req = buildReq("find", col, filter, null, null);
        Map<String, Object> resp = send(req);
        Object data = resp.get("data");
        if (data instanceof List) return (List<Map<String, Object>>) data;
        return DataStore.parseJsonArray(DataStore.toStr(data));
    }

    @SuppressWarnings("unchecked")
    public Optional<Map<String, Object>> findFirst(String col, Map<String, Object> filter) throws Exception {
        String req = buildReq("findFirst", col, filter, null, null);
        Map<String, Object> resp = send(req);
        Object data = resp.get("data");
        if (data == null || "null".equals(data)) return Optional.empty();
        if (data instanceof Map) return Optional.of((Map<String, Object>) data);
        String s = DataStore.toStr(data).trim();
        if (s.equals("null") || s.isEmpty()) return Optional.empty();
        return Optional.of(DataStore.parseJsonObject(s));
    }

    @SuppressWarnings("unchecked")
    public Map<String, Object> insert(String col, Map<String, Object> record) throws Exception {
        String req = buildReq("insert", col, null, null, record);
        Map<String, Object> resp = send(req);
        Object data = resp.get("data");
        if (data instanceof Map) return (Map<String, Object>) data;
        return DataStore.parseJsonObject(DataStore.toStr(data));
    }

    public int update(String col, Map<String, Object> filter, Map<String, Object> updates) throws Exception {
        String req = buildUpdate(col, filter, updates);
        Map<String, Object> resp = send(req);
        return DataStore.toInt(resp.get("data"));
    }

    // ── Request builders ─────────────────────────────────────────────────────

    private static String buildReq(String action, String col,
                                   Map<String, Object> filter,
                                   Map<String, Object> updates,
                                   Map<String, Object> record) {
        StringBuilder sb = new StringBuilder("{");
        sb.append("\"action\":\"").append(action).append("\",");
        sb.append("\"col\":\"").append(col).append("\"");
        if (filter  != null) sb.append(",\"filter\":")  .append(DataStore.serializeObject(filter));
        if (updates != null) sb.append(",\"updates\":") .append(DataStore.serializeObject(updates));
        if (record  != null) sb.append(",\"record\":")  .append(DataStore.serializeObject(record));
        sb.append('}');
        return sb.toString();
    }

    private static String buildUpdate(String col, Map<String, Object> filter, Map<String, Object> updates) {
        return buildReq("update", col, filter, updates, null);
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  DATA MODELS
// ─────────────────────────────────────────────────────────────────────────────
class User {
    private int id; private String username, displayName, avatarColor;
    private long createdAt, lastSeen;
    public User() {}
    public User(int id,String username,String displayName,String avatarColor,long createdAt,long lastSeen){
        this.id=id;this.username=username;this.displayName=displayName;
        this.avatarColor=avatarColor;this.createdAt=createdAt;this.lastSeen=lastSeen;
    }
    public int    getId()           { return id; }         public void setId(int v)              { id=v; }
    public String getUsername()     { return username; }   public void setUsername(String v)     { username=v; }
    public String getDisplayName()  { return displayName; }public void setDisplayName(String v)  { displayName=v; }
    public String getAvatarColor()  { return avatarColor; }public void setAvatarColor(String v)  { avatarColor=v; }
    public long   getCreatedAt()    { return createdAt; }  public void setCreatedAt(long v)      { createdAt=v; }
    public long   getLastSeen()     { return lastSeen; }   public void setLastSeen(long v)       { lastSeen=v; }
    public String getInitial() { return (displayName==null||displayName.isEmpty())?"?":String.valueOf(displayName.charAt(0)).toUpperCase(); }
    @Override public String toString() { return displayName+" (@"+username+")"; }
}

class Message {
    private int id,conversationId,senderId; private String senderName,content,messageType;
    private long sentAt; private boolean deleted;
    public Message() {}
    public Message(int convId,int senderId,String content){
        this.conversationId=convId;this.senderId=senderId;this.content=content;
        this.messageType="TEXT";this.sentAt=System.currentTimeMillis()/1000L;
    }
    public int    getId()              { return id; }              public void setId(int v)             { id=v; }
    public int    getConversationId()  { return conversationId; }  public void setConversationId(int v) { conversationId=v; }
    public int    getSenderId()        { return senderId; }        public void setSenderId(int v)       { senderId=v; }
    public String getSenderName()      { return senderName; }      public void setSenderName(String v)  { senderName=v; }
    public String getContent()         { return content; }         public void setContent(String v)     { content=v; }
    public String getMessageType()     { return messageType; }     public void setMessageType(String v) { messageType=v; }
    public long   getSentAt()          { return sentAt; }          public void setSentAt(long v)        { sentAt=v; }
    public boolean isDeleted()         { return deleted; }         public void setDeleted(boolean v)    { deleted=v; }
}

class Conversation {
    private int id; private List<User> participants; private Message lastMessage;
    private long createdAt, lastMessageAt;
    public Conversation() {}
    public Conversation(int id,List<User> participants){this.id=id;this.participants=participants;}
    public int           getId()              { return id; }              public void setId(int v)               { id=v; }
    public List<User>    getParticipants()    { return participants; }    public void setParticipants(List<User> v){ participants=v; }
    public Message       getLastMessage()     { return lastMessage; }     public void setLastMessage(Message v)  { lastMessage=v; }
    public long          getCreatedAt()       { return createdAt; }       public void setCreatedAt(long v)       { createdAt=v; }
    public long          getLastMessageAt()   { return lastMessageAt; }   public void setLastMessageAt(long v)   { lastMessageAt=v; }
    public User getOtherUser(int myId){
        if(participants==null) return null;
        return participants.stream().filter(u->u.getId()!=myId).findFirst().orElse(null);
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  LOCAL DATA STORE  (server-side only; clients go through NetworkLayer)
// ─────────────────────────────────────────────────────────────────────────────
class DataStore {
    private static final String DATA_DIR = resolveDataDir();
    private static String resolveDataDir() {
        // SECURECHAT_DATA lets Railway mount a persistent volume at a custom path.
        // e.g. SECURECHAT_DATA=/data  →  data stored at /data/
        String env = System.getenv("SECURECHAT_DATA");
        if (env != null && !env.isBlank()) return env.trim();
        return System.getProperty("user.home")+File.separator+".securechat"+File.separator+"data";
    }

    private static DataStore instance;
    private final Map<String,ReentrantReadWriteLock> locks = new ConcurrentHashMap<>();
    private DataStore(){ new File(DATA_DIR).mkdirs(); }

    public static synchronized DataStore getInstance(){
        if(instance==null) instance=new DataStore();
        return instance;
    }

    private ReentrantReadWriteLock lockFor(String col){
        return locks.computeIfAbsent(col,k->new ReentrantReadWriteLock());
    }
    private File fileFor(String col){ return new File(DATA_DIR+File.separator+col+".json"); }

    public List<Map<String,Object>> readAll(String col){
        lockFor(col).readLock().lock();
        try{ return readRaw(col); } finally{ lockFor(col).readLock().unlock(); }
    }

    public Map<String,Object> insert(String col, Map<String,Object> rec){
        lockFor(col).writeLock().lock();
        try{
            List<Map<String,Object>> all=readRaw(col);
            int newId=all.stream().mapToInt(r->toInt(r.get("id"))).max().orElse(0)+1;
            rec.put("id",newId); all.add(rec); writeRaw(col,all); return rec;
        } finally{ lockFor(col).writeLock().unlock(); }
    }

    public int update(String col, Predicate<Map<String,Object>> match, Consumer<Map<String,Object>> upd){
        lockFor(col).writeLock().lock();
        try{
            List<Map<String,Object>> all=readRaw(col);
            int count=0;
            for(Map<String,Object> r:all) if(match.test(r)){ upd.accept(r); count++; }
            if(count>0) writeRaw(col,all); return count;
        } finally{ lockFor(col).writeLock().unlock(); }
    }

    public List<Map<String,Object>> find(String col, Predicate<Map<String,Object>> match){
        List<Map<String,Object>> res=new ArrayList<>();
        for(Map<String,Object> r:readAll(col)) if(match.test(r)) res.add(r);
        return res;
    }

    public Optional<Map<String,Object>> findFirst(String col, Predicate<Map<String,Object>> match){
        return readAll(col).stream().filter(match).findFirst();
    }

    private List<Map<String,Object>> readRaw(String col){
        try{
            File f=fileFor(col); if(!f.exists()) return new ArrayList<>();
            String json=new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8).trim();
            if(json.isEmpty()||json.equals("[]")) return new ArrayList<>();
            return parseJsonArray(json);
        } catch(Exception e){ return new ArrayList<>(); }
    }

    private void writeRaw(String col, List<Map<String,Object>> records){
        try{
            File f=fileFor(col); f.getParentFile().mkdirs();
            String json=serializeArray(records);
            Path tmp=f.toPath().resolveSibling(f.getName()+".tmp");
            Files.write(tmp,json.getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(tmp,f.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } catch(Exception e){ throw new RuntimeException("DataStore write failed: "+e.getMessage(),e); }
    }

    // ── Type helpers ─────────────────────────────────────────────────────────
    public static int    toInt (Object v){ return v instanceof Number?((Number)v).intValue():parseInt(v); }
    public static long   toLong(Object v){ return v instanceof Number?((Number)v).longValue():parseLong(v); }
    public static String toStr (Object v){ return v==null?"":v.toString(); }
    public static boolean toBool(Object v){ return v instanceof Boolean?(Boolean)v:v!=null&&"true".equalsIgnoreCase(v.toString()); }
    private static int  parseInt (Object v){ try{return v==null?0:Integer.parseInt(v.toString());}catch(Exception e){return 0;} }
    private static long parseLong (Object v){ try{return v==null?0L:Long.parseLong(v.toString());}catch(Exception e){return 0L;} }

    // ── JSON serialization ───────────────────────────────────────────────────
    public static String serializeArray(List<Map<String,Object>> list){
        StringBuilder sb=new StringBuilder("[\n");
        for(int i=0;i<list.size();i++){
            sb.append("  ").append(serializeObject(list.get(i)));
            if(i<list.size()-1) sb.append(','); sb.append('\n');
        }
        return sb.append(']').toString();
    }

    public static String serializeObject(Map<String,Object> map){
        StringBuilder sb=new StringBuilder("{");
        List<String> keys=new ArrayList<>(map.keySet());
        for(int i=0;i<keys.size();i++){
            String k=keys.get(i);
            sb.append('"').append(escapeJson(k)).append("\":");
            sb.append(serializeValue(map.get(k)));
            if(i<keys.size()-1) sb.append(',');
        }
        return sb.append('}').toString();
    }

    @SuppressWarnings("unchecked")
    private static String serializeValue(Object v){
        if(v==null) return "null";
        if(v instanceof Boolean) return v.toString();
        if(v instanceof Number)  return v.toString();
        if(v instanceof List){ List<?> l=(List<?>)v; StringBuilder sb=new StringBuilder("[");
            for(int i=0;i<l.size();i++){sb.append(serializeValue(l.get(i)));if(i<l.size()-1)sb.append(',');}
            return sb.append(']').toString(); }
        if(v instanceof Map) return serializeObject((Map<String,Object>)v);
        return '"'+escapeJson(v.toString())+'"';
    }

    private static String escapeJson(String s){
        StringBuilder sb=new StringBuilder(s.length()+8);
        for(int i=0;i<s.length();i++){
            char c=s.charAt(i);
            switch(c){
                case '\\':sb.append("\\\\");break; case '"':sb.append("\\\"");break;
                case '\n':sb.append("\\n"); break; case '\r':sb.append("\\r"); break;
                case '\t':sb.append("\\t"); break; default:sb.append(c);
            }
        }
        return sb.toString();
    }

    // ── JSON parsing ─────────────────────────────────────────────────────────
    public static List<Map<String,Object>> parseJsonArray(String json){
        List<Map<String,Object>> result=new ArrayList<>();
        if(json==null) return result;
        json=json.trim(); if(json.isEmpty()||!json.startsWith("[")) return result;
        int i=1,len=json.length();
        while(i<len){
            char c=json.charAt(i);
            if(isWS(c)||c==','){i++;continue;} if(c==']') break;
            if(c=='{'){int end=findMatchingBrace(json,i);if(end<0)break;
                result.add(parseJsonObject(json.substring(i,end+1)));i=end+1;}
            else{i++;}
        }
        return result;
    }

    public static Map<String,Object> parseJsonObject(String json){
        Map<String,Object> map=new LinkedHashMap<>();
        if(json==null) return map; json=json.trim(); if(!json.startsWith("{")) return map;
        int i=1,len=json.length();
        while(i<len){
            char c=json.charAt(i);
            if(isWS(c)||c==','){i++;continue;} if(c=='}') break; if(c!='"'){i++;continue;}
            int[]keyEnd=new int[1]; String key=readString(json,i,keyEnd); i=keyEnd[0];
            while(i<len&&(isWS(json.charAt(i))||json.charAt(i)==':')) i++;
            int[]valEnd=new int[1]; Object value=readValue(json,i,valEnd); i=valEnd[0];
            map.put(key,value);
        }
        return map;
    }

    private static String readString(String json,int pos,int[]end){
        StringBuilder sb=new StringBuilder(); int i=pos+1,len=json.length();
        while(i<len){ char c=json.charAt(i);
            if(c=='\\'&&i+1<len){ char nx=json.charAt(i+1);
                switch(nx){ case '"':sb.append('"');i+=2;break; case '\\':sb.append('\\');i+=2;break;
                    case 'n':sb.append('\n');i+=2;break; case 'r':sb.append('\r');i+=2;break;
                    case 't':sb.append('\t');i+=2;break;
                    case 'u':if(i+5<len){try{sb.append((char)Integer.parseInt(json.substring(i+2,i+6),16));i+=6;}
                        catch(NumberFormatException e){sb.append('\\');i++;}}else{sb.append('\\');i++;}break;
                    default:sb.append(nx);i+=2;break; }
            } else if(c=='"'){ end[0]=i+1; return sb.toString(); }
            else{ sb.append(c);i++; }
        }
        end[0]=i; return sb.toString();
    }

    private static Object readValue(String json,int pos,int[]end){
        int len=json.length(); while(pos<len&&isWS(json.charAt(pos)))pos++;
        if(pos>=len){end[0]=pos;return null;}
        char c=json.charAt(pos);
        if(c=='"') return readString(json,pos,end);
        if(c=='{'){ int cl=findMatchingBrace(json,pos); if(cl<0){end[0]=pos+1;return null;}
            end[0]=cl+1; return parseJsonObject(json.substring(pos,cl+1)); }
        if(c=='['){ int cl=findMatchingBracket(json,pos); if(cl<0){end[0]=pos+1;return null;}
            end[0]=cl+1; List<Object>list=new ArrayList<>();
            String inner=json.substring(pos+1,cl).trim();
            if(!inner.isEmpty()){ int j=0;
                while(j<inner.length()){ while(j<inner.length()&&(isWS(inner.charAt(j))||inner.charAt(j)==','))j++;
                    if(j>=inner.length())break; int[]el=new int[1]; Object o=readValue(inner,j,el);list.add(o);j=el[0]; }}
            return list; }
        if(json.startsWith("true",pos)){end[0]=pos+4;return Boolean.TRUE;}
        if(json.startsWith("false",pos)){end[0]=pos+5;return Boolean.FALSE;}
        if(json.startsWith("null",pos)){end[0]=pos+4;return null;}
        int start=pos; while(pos<len&&isNumChar(json.charAt(pos)))pos++;
        String num=json.substring(start,pos); end[0]=pos;
        try{ if(num.contains(".")||num.contains("e")||num.contains("E")) return Double.parseDouble(num);
            long lv=Long.parseLong(num); return(lv>=Integer.MIN_VALUE&&lv<=Integer.MAX_VALUE)?(int)lv:lv;
        } catch(NumberFormatException e){ return num; }
    }

    private static int findMatchingBrace   (String j,int s){ return findMatchingPair(j,s,'{','}'); }
    private static int findMatchingBracket (String j,int s){ return findMatchingPair(j,s,'[',']'); }
    private static int findMatchingPair(String json,int start,char open,char close){
        int depth=0,len=json.length();
        for(int i=start;i<len;i++){
            char c=json.charAt(i);
            if(c=='"'){int[]e=new int[1];readString(json,i,e);i=e[0]-1;}
            else if(c==open) depth++;
            else if(c==close){depth--;if(depth==0)return i;}
        }
        return -1;
    }
    private static boolean isWS(char c){ return c==' '||c=='\n'||c=='\r'||c=='\t'; }
    private static boolean isNumChar(char c){ return Character.isDigit(c)||c=='-'||c=='+'||c=='.'||c=='e'||c=='E'; }
}

// ─────────────────────────────────────────────────────────────────────────────
//  REMOTE DATA STORE  – used by client devices; routes calls through NetworkLayer
// ─────────────────────────────────────────────────────────────────────────────
class RemoteDataStore {
    private static RemoteDataStore instance;
    private final NetworkLayer net = NetworkLayer.getInstance();
    private RemoteDataStore() {}
    public static synchronized RemoteDataStore getInstance(){
        if(instance==null) instance=new RemoteDataStore();
        return instance;
    }

    public List<Map<String,Object>> readAll(String col){
        try{ return net.readAll(col); } catch(Exception e){ return new ArrayList<>(); }
    }
    public Map<String,Object> insert(String col, Map<String,Object> rec) throws Exception{
        return net.insert(col, rec);
    }
    public int update(String col, Map<String,Object> filter, Map<String,Object> updates){
        try{ return net.update(col, filter, updates); } catch(Exception e){ return 0; }
    }
    public List<Map<String,Object>> find(String col, Map<String,Object> filter){
        try{ return net.find(col, filter); } catch(Exception e){ return new ArrayList<>(); }
    }
    public Optional<Map<String,Object>> findFirst(String col, Map<String,Object> filter){
        try{ return net.findFirst(col, filter); } catch(Exception e){ return Optional.empty(); }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  ENCRYPTION
// ─────────────────────────────────────────────────────────────────────────────
class EncryptionUtil {
    private static final String ALGO="AES/GCM/NoPadding";
    private static final int KEY_BITS=256,IV_BYTES=12,TAG_BITS=128,SALT_BYTES=16,ITERS=100_000;

    public static SecretKey generateKey(){ try{
        KeyGenerator kg=KeyGenerator.getInstance("AES");kg.init(KEY_BITS,new SecureRandom());return kg.generateKey();
    }catch(NoSuchAlgorithmException e){throw new RuntimeException(e);} }

    public static SecretKey deriveKey(String pw,byte[]salt){ try{
        SecretKeyFactory skf=SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        PBEKeySpec spec=new PBEKeySpec(pw.toCharArray(),salt,ITERS,KEY_BITS);
        return new SecretKeySpec(skf.generateSecret(spec).getEncoded(),"AES");
    }catch(Exception e){throw new RuntimeException("Key derivation failed",e);} }

    public static byte[] generateSalt(){ byte[]s=new byte[SALT_BYTES];new SecureRandom().nextBytes(s);return s; }

    public static EncryptedPayload encrypt(String plaintext,SecretKey key){ try{
        byte[]iv=new byte[IV_BYTES];new SecureRandom().nextBytes(iv);
        Cipher c=Cipher.getInstance(ALGO);c.init(Cipher.ENCRYPT_MODE,key,new GCMParameterSpec(TAG_BITS,iv));
        byte[]ct=c.doFinal(plaintext.getBytes("UTF-8"));
        return new EncryptedPayload(Base64.getEncoder().encodeToString(ct),Base64.getEncoder().encodeToString(iv));
    }catch(Exception e){throw new RuntimeException("Encryption failed",e);} }

    public static String decrypt(String ctB64,String ivB64,SecretKey key){ try{
        byte[]iv=Base64.getDecoder().decode(ivB64); byte[]ct=Base64.getDecoder().decode(ctB64);
        Cipher c=Cipher.getInstance(ALGO);c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(TAG_BITS,iv));
        return new String(c.doFinal(ct),"UTF-8");
    }catch(Exception e){throw new RuntimeException("Decryption failed",e);} }

    public static String    keyToString(SecretKey k){ return Base64.getEncoder().encodeToString(k.getEncoded()); }
    public static SecretKey keyFromString(String b64){ return new SecretKeySpec(Base64.getDecoder().decode(b64),"AES"); }

    public static String hashPassword(String pw){
        byte[]salt=generateSalt(); SecretKey key=deriveKey(pw,salt);
        return "$pbkdf2$"+Base64.getEncoder().encodeToString(salt)+"$"+Base64.getEncoder().encodeToString(key.getEncoded());
    }
    public static boolean verifyPassword(String pw,String stored){ try{
        if(!stored.startsWith("$pbkdf2$")) return false;
        String[]parts=stored.split("\\$");
        byte[]salt=Base64.getDecoder().decode(parts[2]);
        byte[]expected=Base64.getDecoder().decode(parts[3]);
        byte[]actual=deriveKey(pw,salt).getEncoded();
        if(actual.length!=expected.length) return false;
        int diff=0; for(int i=0;i<actual.length;i++) diff|=actual[i]^expected[i]; return diff==0;
    }catch(Exception e){ return false; } }

    public static class EncryptedPayload{ public final String ciphertext,iv;
        EncryptedPayload(String c,String iv){this.ciphertext=c;this.iv=iv;} }
}

// ─────────────────────────────────────────────────────────────────────────────
//  USER SERVICE  – delegates storage to RemoteDataStore
// ─────────────────────────────────────────────────────────────────────────────
class UserService {
    private static final String U="users", C="contacts";
    private static UserService instance;
    private final RemoteDataStore db = RemoteDataStore.getInstance();
    private User currentUser;
    private UserService(){}
    public static synchronized UserService getInstance(){ if(instance==null)instance=new UserService();return instance; }

    public User register(String username,String password,String displayName) throws Exception{
        if(username==null||username.trim().length()<3) throw new Exception("Username must be at least 3 characters.");
        if(password==null||password.length()<6)        throw new Exception("Password must be at least 6 characters.");
        if(displayName==null||displayName.trim().isEmpty()) throw new Exception("Display name cannot be empty.");
        username=username.trim().toLowerCase(); displayName=displayName.trim();
        String fu=username;
        boolean exists=db.findFirst(U,filterEqStr("username",fu)).isPresent();
        if(exists) throw new Exception("Username \""+username+"\" is already taken.");
        String hash=EncryptionUtil.hashPassword(password);
        long now=System.currentTimeMillis()/1000L;
        Map<String,Object> rec=new LinkedHashMap<>();
        rec.put("username",username);rec.put("password_hash",hash);
        rec.put("display_name",displayName);rec.put("avatar_color",avatarColor(username));
        rec.put("created_at",now);rec.put("last_seen",now);
        db.insert(U,rec);
        return login(username,password);
    }

    public User login(String username,String password) throws Exception{
        if(username==null||password==null) throw new Exception("Username and password are required.");
        username=username.trim().toLowerCase();
        Optional<Map<String,Object>> opt=db.findFirst(U,filterEqStr("username",username));
        if(opt.isEmpty()) throw new Exception("User not found.");
        Map<String,Object> rec=opt.get();
        if(!EncryptionUtil.verifyPassword(password,DataStore.toStr(rec.get("password_hash")))) throw new Exception("Incorrect password.");
        long now=System.currentTimeMillis()/1000L;
        int uid=DataStore.toInt(rec.get("id"));
        db.update(U,filterEqInt("id",uid),singleUpdate("last_seen",now));
        currentUser=mapUser(rec); currentUser.setLastSeen(now);
        return currentUser;
    }

    public void logout(){
        if(currentUser!=null) db.update(U,filterEqInt("id",currentUser.getId()),
            singleUpdate("last_seen",System.currentTimeMillis()/1000L));
        currentUser=null;
    }

    public User getCurrentUser(){ return currentUser; }

    public User getUserById(int id){
        return db.findFirst(U,filterEqInt("id",id)).map(this::mapUser).orElse(null);
    }

    public List<User> searchUsers(String query){
        if(query==null||query.trim().isEmpty()) return Collections.emptyList();
        String q=query.trim().toLowerCase();
        int myId=currentUser!=null?currentUser.getId():-1;
        return db.readAll(U).stream()
            .filter(r->DataStore.toInt(r.get("id"))!=myId)
            .filter(r->DataStore.toStr(r.get("username")).toLowerCase().contains(q)
                    ||DataStore.toStr(r.get("display_name")).toLowerCase().contains(q))
            .limit(20).map(this::mapUser).collect(Collectors.toList());
    }

    public void addContact(int contactId) throws Exception{
        if(currentUser==null) throw new Exception("Not logged in.");
        if(contactId==currentUser.getId()) throw new Exception("Cannot add yourself.");
        if(getUserById(contactId)==null) throw new Exception("User not found.");
        if(isContact(contactId)) return;
        Map<String,Object> rec=new LinkedHashMap<>();
        rec.put("user_id",currentUser.getId()); rec.put("contact_id",contactId);
        rec.put("added_at",System.currentTimeMillis()/1000L);
        db.insert(C,rec);
    }

    public List<User> getContacts(){
        if(currentUser==null) return Collections.emptyList();
        int myId=currentUser.getId();
        return db.find(C,filterEqInt("user_id",myId)).stream()
            .map(r->getUserById(DataStore.toInt(r.get("contact_id"))))
            .filter(Objects::nonNull)
            .sorted(Comparator.comparing(u->u.getDisplayName().toLowerCase()))
            .collect(Collectors.toList());
    }

    public boolean isContact(int contactId){
        if(currentUser==null) return false;
        Map<String,Object> f=new LinkedHashMap<>();
        f.put("user_id",String.valueOf(currentUser.getId()));
        f.put("contact_id",String.valueOf(contactId));
        return !db.find(C,f).isEmpty();
    }

    private User mapUser(Map<String,Object> r){
        return new User(DataStore.toInt(r.get("id")),DataStore.toStr(r.get("username")),
            DataStore.toStr(r.get("display_name")),DataStore.toStr(r.get("avatar_color")),
            DataStore.toLong(r.get("created_at")),DataStore.toLong(r.get("last_seen")));
    }
    private String avatarColor(String u){
        String[]colors={"#E74C3C","#E67E22","#F1C40F","#2ECC71","#1ABC9C","#3498DB","#9B59B6","#E91E63","#00BCD4","#FF5722"};
        return colors[Math.abs(u.hashCode())%colors.length];
    }

    // ── Filter helpers ───────────────────────────────────────────────────────
    static Map<String,Object> filterEqInt(String field, int value){
        Map<String,Object> m=new LinkedHashMap<>(); m.put(field,String.valueOf(value)); return m;
    }
    static Map<String,Object> filterEqStr(String field, String value){
        Map<String,Object> m=new LinkedHashMap<>(); m.put(field,value); return m;
    }
    static Map<String,Object> singleUpdate(String field, Object value){
        Map<String,Object> m=new LinkedHashMap<>(); m.put(field,value); return m;
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  MESSAGE SERVICE  – delegates storage to RemoteDataStore
// ─────────────────────────────────────────────────────────────────────────────
class MessageService {
    private static final String CONV="conversations",PART="participants",MSG="messages",KEYS="conv_keys";
    private static MessageService instance;
    private final RemoteDataStore db=RemoteDataStore.getInstance();
    private final UserService userService=UserService.getInstance();
    private final Map<Integer,SecretKey> keyCache=new ConcurrentHashMap<>();
    private MessageService(){}
    public static synchronized MessageService getInstance(){ if(instance==null)instance=new MessageService();return instance; }

    public Conversation getOrCreateConversation(int otherId) throws Exception{
        User me=requireLogin(); int myId=me.getId();
        List<Map<String,Object>> myParts  =db.find(PART,UserService.filterEqInt("user_id",myId));
        List<Map<String,Object>> theirParts=db.find(PART,UserService.filterEqInt("user_id",otherId));
        Set<Integer> mine=myParts.stream().map(r->DataStore.toInt(r.get("conv_id"))).collect(Collectors.toSet());
        Set<Integer> theirs=theirParts.stream().map(r->DataStore.toInt(r.get("conv_id"))).collect(Collectors.toSet());
        mine.retainAll(theirs);
        for(int cid:mine){
            int finalCid=cid;
            long cnt=db.find(PART,UserService.filterEqInt("conv_id",finalCid)).size();
            if(cnt==2) return loadConversation(cid);
        }
        return createConversation(Arrays.asList(myId,otherId));
    }

    private Conversation createConversation(List<Integer> userIds) throws Exception{
        long now=System.currentTimeMillis()/1000L;
        Map<String,Object> convRec=new LinkedHashMap<>();
        convRec.put("created_at",now); convRec.put("last_message_at",now);
        convRec=db.insert(CONV,convRec);
        int convId=DataStore.toInt(convRec.get("id"));
        for(int uid:userIds){
            Map<String,Object> p=new LinkedHashMap<>();
            p.put("conv_id",convId);p.put("user_id",uid);p.put("added_at",now);
            db.insert(PART,p);
        }
        SecretKey convKey=EncryptionUtil.generateKey();
        String ks=EncryptionUtil.keyToString(convKey);
        for(int uid:userIds){
            Map<String,Object> k=new LinkedHashMap<>();
            k.put("conv_id",convId);k.put("user_id",uid);k.put("encrypted_key",ks);
            db.insert(KEYS,k);
        }
        keyCache.put(convId,convKey);
        return loadConversation(convId);
    }

    public List<Conversation> getUserConversations(){
        User me=userService.getCurrentUser(); if(me==null) return Collections.emptyList();
        return db.find(PART,UserService.filterEqInt("user_id",me.getId())).stream()
            .map(r->DataStore.toInt(r.get("conv_id")))
            .map(this::loadConversation).filter(Objects::nonNull)
            .sorted((a,b)->Long.compare(
                b.getLastMessageAt()>0?b.getLastMessageAt():b.getCreatedAt(),
                a.getLastMessageAt()>0?a.getLastMessageAt():a.getCreatedAt()))
            .collect(Collectors.toList());
    }

    private Conversation loadConversation(int convId){
        Optional<Map<String,Object>> opt=db.findFirst(CONV,UserService.filterEqInt("id",convId));
        if(opt.isEmpty()) return null;
        Map<String,Object> rec=opt.get();
        List<User> participants=db.find(PART,UserService.filterEqInt("conv_id",convId)).stream()
            .map(r->userService.getUserById(DataStore.toInt(r.get("user_id"))))
            .filter(Objects::nonNull).collect(Collectors.toList());
        Conversation conv=new Conversation(convId,participants);
        conv.setCreatedAt(DataStore.toLong(rec.get("created_at")));
        conv.setLastMessageAt(DataStore.toLong(rec.get("last_message_at")));
        List<Message> msgs=getMessages(convId,1);
        if(!msgs.isEmpty()) conv.setLastMessage(msgs.get(0));
        return conv;
    }

    public Message sendMessage(int convId,String content) throws Exception{
        User me=requireLogin();
        if(content==null||content.trim().isEmpty()) throw new Exception("Empty message.");
        SecretKey key=getConversationKey(convId);
        EncryptionUtil.EncryptedPayload payload=EncryptionUtil.encrypt(content.trim(),key);
        long now=System.currentTimeMillis()/1000L;
        Map<String,Object> rec=new LinkedHashMap<>();
        rec.put("conv_id",convId);rec.put("sender_id",me.getId());
        rec.put("encrypted_content",payload.ciphertext);rec.put("iv",payload.iv);
        rec.put("message_type","TEXT");rec.put("sent_at",now);rec.put("is_deleted",false);
        rec=db.insert(MSG,rec);
        db.update(CONV,UserService.filterEqInt("id",convId),UserService.singleUpdate("last_message_at",now));
        Message msg=new Message(convId,me.getId(),content.trim());
        msg.setId(DataStore.toInt(rec.get("id"))); msg.setSenderName(me.getDisplayName()); msg.setSentAt(now);
        return msg;
    }

    public List<Message> getMessages(int convId,int limit){
        SecretKey key; try{key=getConversationKey(convId);}catch(Exception e){return Collections.emptyList();}
        List<Map<String,Object>> recs=db.find(MSG,UserService.filterEqInt("conv_id",convId))
            .stream().filter(r->!DataStore.toBool(r.get("is_deleted")))
            .collect(Collectors.toList());
        recs.sort(Comparator.comparingLong(r->DataStore.toLong(r.get("sent_at"))));
        int start=Math.max(0,recs.size()-limit);
        List<Message> msgs=new ArrayList<>();
        for(int i=start;i<recs.size();i++){
            Map<String,Object> r=recs.get(i);
            Message msg=new Message();
            msg.setId(DataStore.toInt(r.get("id"))); msg.setConversationId(convId);
            int sid=DataStore.toInt(r.get("sender_id")); msg.setSenderId(sid);
            User sender=userService.getUserById(sid);
            msg.setSenderName(sender!=null?sender.getDisplayName():"Unknown");
            msg.setSentAt(DataStore.toLong(r.get("sent_at")));
            msg.setMessageType(DataStore.toStr(r.get("message_type")));
            try{ msg.setContent(EncryptionUtil.decrypt(
                DataStore.toStr(r.get("encrypted_content")),DataStore.toStr(r.get("iv")),key));
            }catch(Exception ex){msg.setContent("[Encrypted — cannot decrypt]");}
            msgs.add(msg);
        }
        return msgs;
    }

    public List<Message> getAllMessages(int convId){ return getMessages(convId,Integer.MAX_VALUE); }
    public void clearKeyCache(){ keyCache.clear(); }

    private SecretKey getConversationKey(int convId) throws Exception{
        SecretKey cached=keyCache.get(convId); if(cached!=null) return cached;
        User me=requireLogin();
        Map<String,Object> filter=new LinkedHashMap<>();
        filter.put("conv_id",String.valueOf(convId)); filter.put("user_id",String.valueOf(me.getId()));
        Optional<Map<String,Object>> opt=db.findFirst(KEYS,filter);
        if(opt.isEmpty()) throw new Exception("No encryption key for conversation "+convId);
        SecretKey key=EncryptionUtil.keyFromString(DataStore.toStr(opt.get().get("encrypted_key")));
        keyCache.put(convId,key); return key;
    }
    private User requireLogin() throws Exception{
        User me=userService.getCurrentUser(); if(me==null) throw new Exception("Not logged in."); return me;
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  THEME  &  COMPONENTS  (unchanged from original)
// ─────────────────────────────────────────────────────────────────────────────
class AppTheme {
    public static final Color BG_DARK          = new Color(0x0F,0x0F,0x13);
    public static final Color BG_PANEL         = new Color(0x16,0x16,0x1E);
    public static final Color BG_SIDEBAR       = new Color(0x12,0x12,0x1A);
    public static final Color BG_INPUT         = new Color(0x1E,0x1E,0x2A);
    public static final Color BG_MESSAGE_ME    = new Color(0x5B,0x4F,0xFF);
    public static final Color BG_MESSAGE_OTHER = new Color(0x22,0x22,0x30);
    public static final Color BG_HOVER         = new Color(0x20,0x20,0x2E);
    public static final Color ACCENT           = new Color(0x7C,0x6F,0xFF);
    public static final Color ACCENT_BRIGHT    = new Color(0x9D,0x92,0xFF);
    public static final Color TEXT_PRIMARY     = new Color(0xF0,0xF0,0xF8);
    public static final Color TEXT_SECONDARY   = new Color(0x8A,0x8A,0xA8);
    public static final Color TEXT_MUTED       = new Color(0x55,0x55,0x70);
    public static final Color BORDER           = new Color(0x25,0x25,0x35);
    public static final Color BORDER_FOCUS     = new Color(0x5B,0x4F,0xFF);
    public static final Color SUCCESS          = new Color(0x2E,0xCC,0x71);
    public static final Color ERROR            = new Color(0xFF,0x5A,0x5A);
    public static final Font FONT_BODY     = new Font("Segoe UI",Font.PLAIN,14);
    public static final Font FONT_SMALL    = new Font("Segoe UI",Font.PLAIN,12);
    public static final Font FONT_USERNAME = new Font("Segoe UI",Font.BOLD,13);
    public static final Font FONT_INPUT    = new Font("Segoe UI",Font.PLAIN,14);
    public static final int SIDEBAR_WIDTH=280, AVATAR_SIZE=42, AVATAR_SMALL=32, INPUT_HEIGHT=46;

    public static void applyGlobalDefaults(){
        UIManager.put("Panel.background",BG_DARK);
        UIManager.put("ScrollPane.background",BG_DARK);
        UIManager.put("ScrollBar.thumb",BORDER);
        UIManager.put("ScrollBar.background",BG_DARK);
        UIManager.put("OptionPane.background",BG_PANEL);
        UIManager.put("OptionPane.messageForeground",TEXT_PRIMARY);
    }
    public static Color parseColor(String hex){ try{return Color.decode(hex);}catch(Exception e){return ACCENT;} }
}

class Components {
    private static void styleInput(JTextField c){
        c.setOpaque(false);c.setForeground(AppTheme.TEXT_PRIMARY);
        c.setCaretColor(AppTheme.ACCENT_BRIGHT);c.setFont(AppTheme.FONT_INPUT);
        c.setBorder(new EmptyBorder(10,14,10,14));
    }
    private static void paintInputBg(JComponent c,Graphics g,boolean focused){
        Graphics2D g2=(Graphics2D)g.create();
        g2.setColor(AppTheme.BG_INPUT);g2.fillRoundRect(0,0,c.getWidth(),c.getHeight(),10,10);
        g2.setColor(focused?AppTheme.BORDER_FOCUS:AppTheme.BORDER);
        g2.drawRoundRect(0,0,c.getWidth()-1,c.getHeight()-1,10,10);g2.dispose();
    }
    private static void paintPlaceholder(JComponent c,Graphics g,String ph){
        g.setColor(AppTheme.TEXT_MUTED);g.setFont(c.getFont());
        FontMetrics fm=g.getFontMetrics();
        g.drawString(ph,14,(c.getHeight()+fm.getAscent()-fm.getDescent())/2);
    }

    public static class PrimaryButton extends JButton {
        private boolean hovered=false;
        private final Color bgColor,hoverColor;
        public PrimaryButton(String text){ this(text,AppTheme.ACCENT,AppTheme.ACCENT_BRIGHT); }
        public PrimaryButton(String text,Color bg,Color hover){
            super(text);this.bgColor=bg;this.hoverColor=hover;
            setOpaque(false);setContentAreaFilled(false);setBorderPainted(false);setFocusPainted(false);
            setFont(new Font("Segoe UI",Font.BOLD,14));setForeground(Color.WHITE);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter(){
                public void mouseEntered(MouseEvent e){hovered=true;repaint();}
                public void mouseExited(MouseEvent e){hovered=false;repaint();}
            });
        }
        @Override protected void paintComponent(Graphics g){
            Graphics2D g2=(Graphics2D)g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(hovered?hoverColor:bgColor);g2.fillRoundRect(0,0,getWidth(),getHeight(),10,10);
            g2.dispose();super.paintComponent(g);
        }
    }
    public static class SecondaryButton extends PrimaryButton {
        public SecondaryButton(String text){ super(text,AppTheme.BG_INPUT,AppTheme.BG_HOVER);setForeground(AppTheme.TEXT_SECONDARY); }
    }
    public static class IconButton extends JButton {
        public IconButton(String text){
            super(text);setOpaque(false);setContentAreaFilled(false);setBorderPainted(false);setFocusPainted(false);
            setFont(new Font("Segoe UI Emoji",Font.PLAIN,18));setForeground(AppTheme.TEXT_SECONDARY);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
    }
    public static class StyledTextField extends JTextField {
        private final String placeholder; private boolean focused=false;
        public StyledTextField(String placeholder){ this.placeholder=placeholder; styleInput(this);
            addFocusListener(new FocusAdapter(){
                public void focusGained(FocusEvent e){focused=true;repaint();}
                public void focusLost(FocusEvent e){focused=false;repaint();}
            });
        }
        @Override protected void paintComponent(Graphics g){
            paintInputBg(this,g,focused);super.paintComponent(g);
            if(getText().isEmpty()&&!isFocusOwner()) paintPlaceholder(this,g,placeholder);
        }
    }
    public static class StyledPasswordField extends JPasswordField {
        private final String placeholder; private boolean focused=false;
        public StyledPasswordField(String placeholder){ this.placeholder=placeholder; styleInput(this);
            addFocusListener(new FocusAdapter(){
                public void focusGained(FocusEvent e){focused=true;repaint();}
                public void focusLost(FocusEvent e){focused=false;repaint();}
            });
        }
        @Override protected void paintComponent(Graphics g){
            paintInputBg(this,g,focused);super.paintComponent(g);
            if(getPassword().length==0&&!isFocusOwner()) paintPlaceholder(this,g,placeholder);
        }
    }
    public static class AvatarLabel extends JLabel {
        private final String initial; private final Color color; private final int size;
        public AvatarLabel(String initial,String hexColor,int size){
            this.initial=initial!=null?initial.toUpperCase():"?";
            this.color=AppTheme.parseColor(hexColor);this.size=size;
            setPreferredSize(new Dimension(size,size));
        }
        @Override protected void paintComponent(Graphics g){
            Graphics2D g2=(Graphics2D)g.create();
            g2.setColor(color);g2.fillOval(0,0,size-1,size-1);
            g2.setFont(new Font("Segoe UI",Font.BOLD,(int)(size*0.38)));g2.setColor(Color.WHITE);
            FontMetrics fm=g2.getFontMetrics();
            int tx=(size-fm.stringWidth(initial))/2,ty=(size-fm.getHeight())/2+fm.getAscent();
            g2.drawString(initial,tx,ty);g2.dispose();
        }
    }
    public static JScrollPane darkScrollPane(Component view){
        JScrollPane sp=new JScrollPane(view);sp.setBorder(BorderFactory.createEmptyBorder());
        sp.setBackground(AppTheme.BG_DARK);sp.getViewport().setBackground(AppTheme.BG_DARK);return sp;
    }
}

// ─────────────────────────────────────────────────────────────────────────────
//  UI WINDOWS  (unchanged logic; only wiring updated)
// ─────────────────────────────────────────────────────────────────────────────
class AddContactDialog extends JDialog {
    private final UserService userService=UserService.getInstance();
    private final Consumer<User> onContactAdded;
    private Components.StyledTextField searchField;
    private JPanel resultsPanel; private JLabel statusLabel;

    public AddContactDialog(Frame parent,Consumer<User> onContactAdded){
        super(parent,"Add Contact",true);this.onContactAdded=onContactAdded;
        setSize(400,480);setLocationRelativeTo(parent);setResizable(false);
        getContentPane().setBackground(AppTheme.BG_PANEL);initUI();setVisible(true);
    }
    private void initUI(){
        JPanel root=new JPanel(new BorderLayout());root.setBackground(AppTheme.BG_PANEL);
        root.setBorder(new EmptyBorder(24,24,24,24));
        JLabel title=new JLabel("Find People");title.setFont(new Font("Segoe UI",Font.BOLD,20));
        title.setForeground(AppTheme.TEXT_PRIMARY);title.setBorder(new EmptyBorder(0,0,16,0));
        root.add(title,BorderLayout.NORTH);
        JPanel center=new JPanel();center.setLayout(new BoxLayout(center,BoxLayout.Y_AXIS));center.setOpaque(false);
        JLabel hint=new JLabel("Search by username or display name");
        hint.setFont(AppTheme.FONT_SMALL);hint.setForeground(AppTheme.TEXT_MUTED);hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        searchField=new Components.StyledTextField("Search users...");
        searchField.setMaximumSize(new Dimension(Integer.MAX_VALUE,AppTheme.INPUT_HEIGHT));
        searchField.setAlignmentX(Component.LEFT_ALIGNMENT);
        Components.PrimaryButton searchBtn=new Components.PrimaryButton("Search");
        searchBtn.setMaximumSize(new Dimension(Integer.MAX_VALUE,42));searchBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
        searchBtn.addActionListener(e->doSearch()); searchField.addActionListener(e->doSearch());
        statusLabel=new JLabel(" ");statusLabel.setFont(AppTheme.FONT_SMALL);
        statusLabel.setForeground(AppTheme.TEXT_MUTED);statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        resultsPanel=new JPanel();resultsPanel.setLayout(new BoxLayout(resultsPanel,BoxLayout.Y_AXIS));resultsPanel.setOpaque(false);
        JScrollPane scroll=Components.darkScrollPane(resultsPanel);
        scroll.setPreferredSize(new Dimension(350,250));scroll.setMaximumSize(new Dimension(Integer.MAX_VALUE,250));
        center.add(hint);center.add(Box.createVerticalStrut(8));center.add(searchField);
        center.add(Box.createVerticalStrut(10));center.add(searchBtn);center.add(Box.createVerticalStrut(10));
        center.add(statusLabel);center.add(Box.createVerticalStrut(8));center.add(scroll);
        root.add(center,BorderLayout.CENTER);
        Components.SecondaryButton closeBtn=new Components.SecondaryButton("Close");
        closeBtn.addActionListener(e->dispose());
        JPanel footer=new JPanel(new FlowLayout(FlowLayout.RIGHT));footer.setOpaque(false);footer.add(closeBtn);
        root.add(footer,BorderLayout.SOUTH);setContentPane(root);
    }
    private void doSearch(){
        String query=searchField.getText().trim();
        if(query.isEmpty()){statusLabel.setText("Please enter a search term.");return;}
        statusLabel.setText("Searching...");resultsPanel.removeAll();
        SwingWorker<List<User>,Void> w=new SwingWorker<>(){
            protected List<User> doInBackground(){return userService.searchUsers(query);}
            protected void done(){try{
                List<User> users=get();
                if(users.isEmpty()){statusLabel.setText("No users found.");}
                else{statusLabel.setText(users.size()+" user(s) found");
                    for(User u:users){resultsPanel.add(buildUserRow(u));resultsPanel.add(Box.createVerticalStrut(6));}
                    resultsPanel.revalidate();resultsPanel.repaint();}
            }catch(Exception e){statusLabel.setText("Search failed.");}}
        };w.execute();
    }
    private JPanel buildUserRow(User user){
        JPanel row=new JPanel(new BorderLayout(10,0));row.setBorder(new EmptyBorder(10,12,10,12));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE,60));row.setBackground(AppTheme.BG_INPUT);row.setOpaque(true);
        Components.AvatarLabel avatar=new Components.AvatarLabel(user.getInitial(),user.getAvatarColor(),AppTheme.AVATAR_SMALL);
        JPanel info=new JPanel(new GridLayout(2,1,0,2));info.setOpaque(false);
        JLabel nameLabel=new JLabel(user.getDisplayName());nameLabel.setFont(AppTheme.FONT_USERNAME);nameLabel.setForeground(AppTheme.TEXT_PRIMARY);
        JLabel unLabel=new JLabel("@"+user.getUsername());unLabel.setFont(AppTheme.FONT_SMALL);unLabel.setForeground(AppTheme.TEXT_MUTED);
        info.add(nameLabel);info.add(unLabel);
        boolean already=userService.isContact(user.getId());
        JButton addBtn;
        if(already){addBtn=new JButton("Added");addBtn.setEnabled(false);}
        else{addBtn=new Components.PrimaryButton("+ Add");
            addBtn.addActionListener(e->{try{userService.addContact(user.getId());addBtn.setText("Added");addBtn.setEnabled(false);
                if(onContactAdded!=null)onContactAdded.accept(user);}
                catch(Exception ex){JOptionPane.showMessageDialog(this,ex.getMessage(),"Error",JOptionPane.ERROR_MESSAGE);}});}
        row.add(avatar,BorderLayout.WEST);row.add(info,BorderLayout.CENTER);row.add(addBtn,BorderLayout.EAST);
        return row;
    }
}

class ChatPanel extends JPanel {
    private static final String PLACEHOLDER="Message...";
    private final Conversation conversation; private final User currentUser;
    private final MessageService messageService=MessageService.getInstance();
    private JPanel messagesContainer; private JScrollPane scrollPane;
    private JTextArea inputField; private Timer pollTimer; private int lastMessageId=-1;

    public ChatPanel(Conversation conversation,User currentUser){
        this.conversation=conversation;this.currentUser=currentUser;
        setLayout(new BorderLayout());setBackground(AppTheme.BG_DARK);
        initUI();loadMessages();startPolling();
    }
    private void initUI(){
        add(buildHeader(),BorderLayout.NORTH);
        messagesContainer=new JPanel();messagesContainer.setLayout(new BoxLayout(messagesContainer,BoxLayout.Y_AXIS));
        messagesContainer.setBackground(AppTheme.BG_DARK);messagesContainer.setBorder(new EmptyBorder(16,16,8,16));
        scrollPane=Components.darkScrollPane(messagesContainer);scrollPane.setBorder(BorderFactory.createEmptyBorder());
        add(scrollPane,BorderLayout.CENTER);add(buildInputArea(),BorderLayout.SOUTH);
    }
    private JPanel buildHeader(){
        JPanel header=new JPanel(new BorderLayout(12,0));header.setBorder(new EmptyBorder(14,20,14,20));
        header.setPreferredSize(new Dimension(0,70));header.setBackground(AppTheme.BG_SIDEBAR);
        User other=conversation.getOtherUser(currentUser.getId());if(other==null)return header;
        Components.AvatarLabel avatar=new Components.AvatarLabel(other.getInitial(),other.getAvatarColor(),AppTheme.AVATAR_SIZE);
        JPanel namePanel=new JPanel(new GridLayout(2,1,0,2));namePanel.setOpaque(false);
        JLabel nameLabel=new JLabel(other.getDisplayName());nameLabel.setFont(new Font("Segoe UI",Font.BOLD,15));nameLabel.setForeground(AppTheme.TEXT_PRIMARY);
        JLabel subLabel=new JLabel("@"+other.getUsername()+"  -  Encrypted");subLabel.setFont(AppTheme.FONT_SMALL);subLabel.setForeground(AppTheme.TEXT_MUTED);
        namePanel.add(nameLabel);namePanel.add(subLabel);
        JPanel left=new JPanel(new FlowLayout(FlowLayout.LEFT,12,0));left.setOpaque(false);left.add(avatar);left.add(namePanel);
        header.add(left,BorderLayout.WEST);return header;
    }
    private JPanel buildInputArea(){
        JPanel outer=new JPanel(new BorderLayout());outer.setBorder(new EmptyBorder(12,16,16,16));outer.setBackground(AppTheme.BG_SIDEBAR);
        inputField=new JTextArea(2,40);inputField.setForeground(AppTheme.TEXT_PRIMARY);inputField.setCaretColor(AppTheme.ACCENT_BRIGHT);
        inputField.setFont(AppTheme.FONT_INPUT);inputField.setBorder(new EmptyBorder(10,14,10,14));
        inputField.setLineWrap(true);inputField.setWrapStyleWord(true);showPlaceholder();
        inputField.addFocusListener(new FocusAdapter(){
            public void focusGained(FocusEvent e){if(isPlaceholder())clearPlaceholder();}
            public void focusLost(FocusEvent e){if(inputField.getText().isEmpty())showPlaceholder();}
        });
        inputField.addKeyListener(new KeyAdapter(){
            public void keyPressed(KeyEvent e){if(e.getKeyCode()==KeyEvent.VK_ENTER&&!e.isShiftDown()){e.consume();sendMessage();}}
        });
        JScrollPane inputScroll=new JScrollPane(inputField);inputScroll.setBorder(BorderFactory.createEmptyBorder());
        Components.IconButton sendBtn=new Components.IconButton(">");sendBtn.addActionListener(e->sendMessage());
        outer.add(inputScroll,BorderLayout.CENTER);outer.add(sendBtn,BorderLayout.EAST);return outer;
    }
    private void loadMessages(){
        SwingWorker<List<Message>,Void> w=new SwingWorker<>(){
            protected List<Message> doInBackground(){return messageService.getAllMessages(conversation.getId());}
            protected void done(){try{
                List<Message> msgs=get();messagesContainer.removeAll();
                for(Message msg:msgs)addMessageBubble(msg);scrollToBottom();
                if(!msgs.isEmpty())lastMessageId=msgs.get(msgs.size()-1).getId();
            }catch(Exception ignored){}}
        };w.execute();
    }
    private void sendMessage(){
        String text=inputField.getText().trim();if(text.isEmpty()||isPlaceholder())return;
        inputField.setText("");inputField.setForeground(AppTheme.TEXT_PRIMARY);
        SwingWorker<Message,Void> w=new SwingWorker<>(){
            protected Message doInBackground() throws Exception{return messageService.sendMessage(conversation.getId(),text);}
            protected void done(){try{
                Message msg=get();addMessageBubble(msg);lastMessageId=msg.getId();scrollToBottom();
            }catch(Exception e){JOptionPane.showMessageDialog(ChatPanel.this,"Failed: "+e.getMessage(),"Error",JOptionPane.ERROR_MESSAGE);}}
        };w.execute();
    }
    private void addMessageBubble(Message msg){
        boolean isMe=msg.getSenderId()==currentUser.getId();
        JPanel bubble=createBubble(msg,isMe);
        messagesContainer.add(bubble);messagesContainer.add(Box.createVerticalStrut(4));
        messagesContainer.revalidate();messagesContainer.repaint();
    }
    private JPanel createBubble(Message msg,boolean isMe){
        JPanel wrapper=new JPanel(new FlowLayout(isMe?FlowLayout.RIGHT:FlowLayout.LEFT,0,0));wrapper.setOpaque(false);
        JPanel bubble=new JPanel(new BorderLayout(0,4));bubble.setBorder(new EmptyBorder(10,14,8,14));
        bubble.setBackground(isMe?AppTheme.BG_MESSAGE_ME:AppTheme.BG_MESSAGE_OTHER);bubble.setOpaque(true);
        JLabel msgLabel=new JLabel("<html><body style='width:240px'>"+escHtml(msg.getContent())+"</body></html>");
        msgLabel.setFont(AppTheme.FONT_BODY);msgLabel.setForeground(isMe?Color.WHITE:AppTheme.TEXT_PRIMARY);
        JLabel timeLabel=new JLabel(fmtTime(msg.getSentAt()));
        timeLabel.setFont(new Font("Segoe UI",Font.PLAIN,10));
        timeLabel.setForeground(isMe?new Color(255,255,255,140):AppTheme.TEXT_MUTED);
        if(!isMe){JLabel senderLabel=new JLabel(msg.getSenderName()!=null?msg.getSenderName():"");
            senderLabel.setFont(new Font("Segoe UI",Font.BOLD,11));senderLabel.setForeground(AppTheme.ACCENT_BRIGHT);
            bubble.add(senderLabel,BorderLayout.NORTH);}
        bubble.add(msgLabel,BorderLayout.CENTER);bubble.add(timeLabel,BorderLayout.SOUTH);
        wrapper.add(bubble);return wrapper;
    }
    private void startPolling(){pollTimer=new Timer(2000,e->pollNewMessages());pollTimer.start();}
    private void pollNewMessages(){
        SwingWorker<List<Message>,Void> w=new SwingWorker<>(){
            protected List<Message> doInBackground(){return messageService.getAllMessages(conversation.getId());}
            protected void done(){try{
                List<Message> msgs=get();int newCount=0;
                for(Message msg:msgs){if(msg.getId()>lastMessageId){
                    if(msg.getSenderId()!=currentUser.getId()){addMessageBubble(msg);newCount++;}
                    lastMessageId=Math.max(lastMessageId,msg.getId());}}
                if(newCount>0)scrollToBottom();
            }catch(Exception ignored){}}
        };w.execute();
    }
    public void stopPolling(){if(pollTimer!=null)pollTimer.stop();}
    private void scrollToBottom(){SwingUtilities.invokeLater(()->{
        JScrollBar bar=scrollPane.getVerticalScrollBar();bar.setValue(bar.getMaximum());});}
    private String fmtTime(long epochSeconds){
        Date d=new Date(epochSeconds*1000);
        Calendar cal=Calendar.getInstance();cal.add(Calendar.DATE,-1);
        return d.after(cal.getTime())?new SimpleDateFormat("HH:mm").format(d):new SimpleDateFormat("MMM d, HH:mm").format(d);
    }
    private String escHtml(String s){
        if(s==null)return "";
        return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\n","<br>");
    }
    private boolean isPlaceholder(){return PLACEHOLDER.equals(inputField.getText());}
    private void clearPlaceholder(){inputField.setText("");inputField.setForeground(AppTheme.TEXT_PRIMARY);}
    private void showPlaceholder(){inputField.setText(PLACEHOLDER);inputField.setForeground(AppTheme.TEXT_MUTED);}
}

class MainWindow extends JFrame {
    private final User currentUser;
    private final UserService userService=UserService.getInstance();
    private final MessageService messageService=MessageService.getInstance();
    private JPanel conversationListPanel, mainPanel;
    private ChatPanel activeChatPanel;
    private final Map<Integer,ChatPanel> chatPanels=new HashMap<>();
    private Timer sidebarRefreshTimer;

    public MainWindow(User user){
        this.currentUser=user;
        setTitle("SecureChat – "+user.getDisplayName());
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(960,680);setMinimumSize(new Dimension(720,500));setLocationRelativeTo(null);
        AppTheme.applyGlobalDefaults();initUI();setVisible(true);startSidebarRefresh();
    }
    private void initUI(){
        JSplitPane split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setDividerLocation(AppTheme.SIDEBAR_WIDTH);split.setDividerSize(0);
        split.setBorder(null);split.setContinuousLayout(true);
        split.setLeftComponent(buildSidebar());
        mainPanel=new JPanel(new CardLayout());mainPanel.setBackground(AppTheme.BG_DARK);
        mainPanel.add(buildEmptyState(),"EMPTY");
        ((CardLayout)mainPanel.getLayout()).show(mainPanel,"EMPTY");
        split.setRightComponent(mainPanel);setContentPane(split);
    }
    private JPanel buildSidebar(){
        JPanel sidebar=new JPanel(new BorderLayout());sidebar.setBackground(AppTheme.BG_SIDEBAR);
        sidebar.add(buildSidebarHeader(),BorderLayout.NORTH);
        conversationListPanel=new JPanel();conversationListPanel.setLayout(new BoxLayout(conversationListPanel,BoxLayout.Y_AXIS));
        conversationListPanel.setBackground(AppTheme.BG_SIDEBAR);conversationListPanel.setBorder(new EmptyBorder(8,0,8,0));
        JScrollPane listScroll=Components.darkScrollPane(conversationListPanel);
        listScroll.setBackground(AppTheme.BG_SIDEBAR);listScroll.getViewport().setBackground(AppTheme.BG_SIDEBAR);
        sidebar.add(listScroll,BorderLayout.CENTER);sidebar.add(buildSidebarFooter(),BorderLayout.SOUTH);
        refreshConversationList();return sidebar;
    }
    private JPanel buildSidebarHeader(){
        JPanel p=new JPanel(new BorderLayout(10,0));p.setBorder(new EmptyBorder(16,16,16,16));
        p.setPreferredSize(new Dimension(0,80));p.setBackground(AppTheme.BG_SIDEBAR);
        Components.AvatarLabel avatar=new Components.AvatarLabel(currentUser.getInitial(),currentUser.getAvatarColor(),AppTheme.AVATAR_SIZE);
        JPanel info=new JPanel(new GridLayout(2,1,0,2));info.setOpaque(false);
        JLabel nameLabel=new JLabel(currentUser.getDisplayName());nameLabel.setFont(new Font("Segoe UI",Font.BOLD,14));nameLabel.setForeground(AppTheme.TEXT_PRIMARY);
        JLabel unLabel=new JLabel("@"+currentUser.getUsername());unLabel.setFont(AppTheme.FONT_SMALL);unLabel.setForeground(AppTheme.TEXT_MUTED);
        info.add(nameLabel);info.add(unLabel);p.add(avatar,BorderLayout.WEST);p.add(info,BorderLayout.CENTER);return p;
    }
    private JPanel buildSidebarFooter(){
        JPanel p=new JPanel(new BorderLayout());p.setBorder(new EmptyBorder(12,12,12,12));p.setBackground(AppTheme.BG_SIDEBAR);
        JPanel buttons=new JPanel(new GridLayout(1,2,8,0));buttons.setOpaque(false);
        Components.PrimaryButton newChat=new Components.PrimaryButton("New Chat");newChat.setFont(new Font("Segoe UI",Font.BOLD,12));
        newChat.addActionListener(e->showNewChatDialog());
        Components.SecondaryButton addContact=new Components.SecondaryButton("Add");addContact.setFont(new Font("Segoe UI",Font.BOLD,12));
        addContact.addActionListener(e->new AddContactDialog(this,u->refreshConversationList()));
        buttons.add(newChat);buttons.add(addContact);
        JButton signOut=new JButton("Sign Out");signOut.setOpaque(false);signOut.setContentAreaFilled(false);
        signOut.setBorderPainted(false);signOut.setFocusPainted(false);signOut.setFont(AppTheme.FONT_SMALL);
        signOut.setForeground(AppTheme.TEXT_MUTED);signOut.addActionListener(e->signOut());
        p.add(buttons,BorderLayout.CENTER);p.add(signOut,BorderLayout.SOUTH);return p;
    }
    private void refreshConversationList(){
        SwingWorker<List<Conversation>,Void> w=new SwingWorker<>(){
            protected List<Conversation> doInBackground(){return messageService.getUserConversations();}
            protected void done(){try{
                List<Conversation> convs=get();conversationListPanel.removeAll();
                if(convs.isEmpty()){JLabel empty=new JLabel("No conversations yet.",SwingConstants.CENTER);
                    empty.setFont(AppTheme.FONT_SMALL);empty.setForeground(AppTheme.TEXT_MUTED);
                    empty.setBorder(new EmptyBorder(24,0,0,0));empty.setAlignmentX(Component.CENTER_ALIGNMENT);
                    conversationListPanel.add(empty);}
                for(Conversation conv:convs)conversationListPanel.add(buildConvRow(conv));
                conversationListPanel.revalidate();conversationListPanel.repaint();
            }catch(Exception ignored){}}
        };w.execute();
    }
    private JPanel buildConvRow(Conversation conv){
        User other=conv.getOtherUser(currentUser.getId());if(other==null)return new JPanel();
        JPanel row=new JPanel(new BorderLayout(10,0));row.setBorder(new EmptyBorder(10,16,10,16));
        row.setMaximumSize(new Dimension(Integer.MAX_VALUE,68));row.setBackground(AppTheme.BG_SIDEBAR);
        row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        row.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){openConversation(conv);}});
        Components.AvatarLabel avatar=new Components.AvatarLabel(other.getInitial(),other.getAvatarColor(),AppTheme.AVATAR_SIZE);
        JPanel info=new JPanel(new GridLayout(2,1,0,3));info.setOpaque(false);
        JLabel nameLabel=new JLabel(other.getDisplayName());nameLabel.setFont(AppTheme.FONT_USERNAME);nameLabel.setForeground(AppTheme.TEXT_PRIMARY);
        String preview="";
        if(conv.getLastMessage()!=null){String c=conv.getLastMessage().getContent();
            boolean mine=conv.getLastMessage().getSenderId()==currentUser.getId();
            String pfx=mine?"You: ":"";preview=pfx+(c!=null&&c.length()>30?c.substring(0,30)+"...":c);}
        JLabel prevLabel=new JLabel(preview.isEmpty()?"No messages yet":preview);
        prevLabel.setFont(AppTheme.FONT_SMALL);prevLabel.setForeground(AppTheme.TEXT_MUTED);
        info.add(nameLabel);info.add(prevLabel);row.add(avatar,BorderLayout.WEST);row.add(info,BorderLayout.CENTER);return row;
    }
    private void openConversation(Conversation conv){
        if(activeChatPanel!=null)activeChatPanel.stopPolling();
        ChatPanel chat=chatPanels.computeIfAbsent(conv.getId(),id->{
            ChatPanel cp=new ChatPanel(conv,currentUser);mainPanel.add(cp,"CONV_"+id);return cp;});
        activeChatPanel=chat;((CardLayout)mainPanel.getLayout()).show(mainPanel,"CONV_"+conv.getId());
    }
    private void showNewChatDialog(){
        List<User> contacts=userService.getContacts();
        if(contacts.isEmpty()){JOptionPane.showMessageDialog(this,"You have no contacts yet. Use 'Add' first.","No Contacts",JOptionPane.INFORMATION_MESSAGE);return;}
        JDialog dialog=new JDialog(this,"Start a Conversation",true);
        dialog.setSize(360,440);dialog.setLocationRelativeTo(this);dialog.getContentPane().setBackground(AppTheme.BG_PANEL);
        JPanel root=new JPanel(new BorderLayout());root.setBackground(AppTheme.BG_PANEL);root.setBorder(new EmptyBorder(20,20,20,20));
        JLabel title=new JLabel("Choose a Contact");title.setFont(new Font("Segoe UI",Font.BOLD,18));
        title.setForeground(AppTheme.TEXT_PRIMARY);title.setBorder(new EmptyBorder(0,0,16,0));root.add(title,BorderLayout.NORTH);
        JPanel list=new JPanel();list.setLayout(new BoxLayout(list,BoxLayout.Y_AXIS));list.setBackground(AppTheme.BG_PANEL);
        for(User contact:contacts){
            JPanel row=new JPanel(new BorderLayout(10,0));row.setBorder(new EmptyBorder(10,8,10,8));
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE,60));row.setBackground(AppTheme.BG_PANEL);
            row.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            row.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent e){dialog.dispose();startChatWith(contact);}});
            Components.AvatarLabel av=new Components.AvatarLabel(contact.getInitial(),contact.getAvatarColor(),AppTheme.AVATAR_SMALL);
            JPanel info=new JPanel(new GridLayout(2,1,0,2));info.setOpaque(false);
            JLabel name=new JLabel(contact.getDisplayName());name.setFont(AppTheme.FONT_USERNAME);name.setForeground(AppTheme.TEXT_PRIMARY);
            JLabel uname=new JLabel("@"+contact.getUsername());uname.setFont(AppTheme.FONT_SMALL);uname.setForeground(AppTheme.TEXT_MUTED);
            info.add(name);info.add(uname);row.add(av,BorderLayout.WEST);row.add(info,BorderLayout.CENTER);
            list.add(row);list.add(Box.createVerticalStrut(2));}
        JScrollPane scroll=Components.darkScrollPane(list);scroll.getViewport().setBackground(AppTheme.BG_PANEL);root.add(scroll,BorderLayout.CENTER);
        Components.SecondaryButton closeBtn=new Components.SecondaryButton("Cancel");closeBtn.addActionListener(e->dialog.dispose());
        JPanel footer=new JPanel(new FlowLayout(FlowLayout.RIGHT));footer.setOpaque(false);footer.add(closeBtn);root.add(footer,BorderLayout.SOUTH);
        dialog.setContentPane(root);dialog.setVisible(true);
    }
    private void startChatWith(User contact){
        SwingWorker<Conversation,Void> w=new SwingWorker<>(){
            protected Conversation doInBackground() throws Exception{return messageService.getOrCreateConversation(contact.getId());}
            protected void done(){try{Conversation conv=get();refreshConversationList();openConversation(conv);}
                catch(Exception e){JOptionPane.showMessageDialog(MainWindow.this,"Could not open chat: "+e.getMessage(),"Error",JOptionPane.ERROR_MESSAGE);}}
        };w.execute();
    }
    private JPanel buildEmptyState(){
        JPanel p=new JPanel(new GridBagLayout());p.setBackground(AppTheme.BG_DARK);
        JPanel inner=new JPanel();inner.setLayout(new BoxLayout(inner,BoxLayout.Y_AXIS));inner.setOpaque(false);
        JLabel title=new JLabel("Select a conversation");title.setFont(new Font("Segoe UI",Font.BOLD,20));
        title.setForeground(AppTheme.TEXT_PRIMARY);title.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel sub=new JLabel("or start a new one with a contact");sub.setFont(AppTheme.FONT_BODY);
        sub.setForeground(AppTheme.TEXT_MUTED);sub.setAlignmentX(Component.CENTER_ALIGNMENT);
        inner.add(title);inner.add(Box.createVerticalStrut(8));inner.add(sub);p.add(inner);return p;
    }
    private void startSidebarRefresh(){sidebarRefreshTimer=new Timer(5000,e->refreshConversationList());sidebarRefreshTimer.start();}
    private void signOut(){
        int res=JOptionPane.showConfirmDialog(this,"Sign out of SecureChat?","Sign Out",JOptionPane.YES_NO_OPTION);
        if(res==JOptionPane.YES_OPTION){
            if(sidebarRefreshTimer!=null)sidebarRefreshTimer.stop();
            if(activeChatPanel!=null)activeChatPanel.stopPolling();
            messageService.clearKeyCache();userService.logout();dispose();
            SwingUtilities.invokeLater(ModeSelectionWindow::new); // go back to mode selector
        }
    }
}

class LoginWindow extends JFrame {
    private final UserService userService=UserService.getInstance();
    private JPanel cardPanel; private CardLayout cardLayout;
    private Components.StyledTextField loginUsernameField;
    private Components.StyledPasswordField loginPasswordField;
    private JLabel loginErrorLabel;
    private Components.StyledTextField regUsernameField;
    private Components.StyledPasswordField regPasswordField,regConfirmField;
    private Components.StyledTextField regDisplayNameField;
    private JLabel regErrorLabel;

    public LoginWindow(){
        AppTheme.applyGlobalDefaults();setTitle("SecureChat – Sign In");
        setDefaultCloseOperation(EXIT_ON_CLOSE);setSize(440,600);setLocationRelativeTo(null);
        setResizable(false);setBackground(AppTheme.BG_DARK);initUI();setVisible(true);
    }
    private void initUI(){
        JPanel root=new JPanel(new BorderLayout());root.setBackground(AppTheme.BG_DARK);
        root.add(buildHeader(),BorderLayout.NORTH);
        cardLayout=new CardLayout();cardPanel=new JPanel(cardLayout);cardPanel.setOpaque(false);
        cardPanel.add(buildLoginPanel(),"LOGIN");cardPanel.add(buildRegisterPanel(),"REGISTER");
        root.add(cardPanel,BorderLayout.CENTER);root.add(buildTabBar(),BorderLayout.SOUTH);setContentPane(root);
    }
    private JPanel buildHeader(){
        JPanel p=new JPanel();p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS));p.setOpaque(false);p.setBorder(new EmptyBorder(40,40,20,40));
        JLabel title=new JLabel("SecureChat",SwingConstants.CENTER);title.setFont(new Font("Segoe UI",Font.BOLD,28));
        title.setForeground(AppTheme.TEXT_PRIMARY);title.setAlignmentX(Component.CENTER_ALIGNMENT);
        JLabel subtitle=new JLabel("End-to-end encrypted messaging",SwingConstants.CENTER);
        subtitle.setFont(AppTheme.FONT_SMALL);subtitle.setForeground(AppTheme.TEXT_MUTED);subtitle.setAlignmentX(Component.CENTER_ALIGNMENT);
        p.add(title);p.add(Box.createVerticalStrut(8));p.add(subtitle);return p;
    }
    private JPanel buildTabBar(){
        JPanel p=new JPanel(new GridLayout(1,2));p.setOpaque(false);p.setBorder(new EmptyBorder(0,40,30,40));
        JButton loginTab=new JButton("Sign In"),regTab=new JButton("Register");
        for(JButton b:new JButton[]{loginTab,regTab}){
            b.setOpaque(false);b.setContentAreaFilled(false);b.setBorderPainted(false);b.setFocusPainted(false);
            b.setFont(new Font("Segoe UI",Font.PLAIN,13));b.setForeground(AppTheme.TEXT_SECONDARY);
            b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));}
        loginTab.addActionListener(e->{cardLayout.show(cardPanel,"LOGIN");highlight(loginTab,regTab);});
        regTab.addActionListener(e->{cardLayout.show(cardPanel,"REGISTER");highlight(regTab,loginTab);});
        highlight(loginTab,regTab);p.add(loginTab);p.add(regTab);return p;
    }
    private void highlight(JButton a,JButton i){
        a.setFont(new Font("Segoe UI",Font.BOLD,13));a.setForeground(AppTheme.ACCENT_BRIGHT);
        i.setFont(new Font("Segoe UI",Font.PLAIN,13));i.setForeground(AppTheme.TEXT_SECONDARY);
    }
    private JPanel buildLoginPanel(){
        JPanel p=panel();loginUsernameField=new Components.StyledTextField("Username");
        loginPasswordField=new Components.StyledPasswordField("Password");loginErrorLabel=errLabel();
        Components.PrimaryButton btn=new Components.PrimaryButton("Sign In");
        btn.setMaximumSize(new Dimension(Integer.MAX_VALUE,46));btn.setAlignmentX(Component.LEFT_ALIGNMENT);
        btn.addActionListener(e->doLogin());loginPasswordField.addActionListener(e->doLogin());
        loginUsernameField.addActionListener(e->loginPasswordField.requestFocus());
        for(JComponent c:new JComponent[]{loginUsernameField,loginPasswordField}){
            c.setMaximumSize(new Dimension(Integer.MAX_VALUE,AppTheme.INPUT_HEIGHT));c.setAlignmentX(Component.LEFT_ALIGNMENT);}
        loginErrorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(fLabel("Username"));p.add(Box.createVerticalStrut(6));p.add(loginUsernameField);
        p.add(Box.createVerticalStrut(14));p.add(fLabel("Password"));p.add(Box.createVerticalStrut(6));p.add(loginPasswordField);
        p.add(Box.createVerticalStrut(8));p.add(loginErrorLabel);p.add(Box.createVerticalStrut(20));p.add(btn);return p;
    }
    private void doLogin(){
        String username=loginUsernameField.getText().trim();
        String password=new String(loginPasswordField.getPassword());
        loginErrorLabel.setText(" ");
        if(username.isEmpty()||password.isEmpty()){showErr(loginErrorLabel,"Please fill in all fields.");return;}
        SwingWorker<User,Void> w=new SwingWorker<>(){
            protected User doInBackground() throws Exception{return userService.login(username,password);}
            protected void done(){try{openMain(get());}
                catch(Exception e){showErr(loginErrorLabel,e.getCause()!=null?e.getCause().getMessage():e.getMessage());}}
        };w.execute();
    }
    private JPanel buildRegisterPanel(){
        JPanel p=panel();regDisplayNameField=new Components.StyledTextField("Your full name");
        regUsernameField=new Components.StyledTextField("Choose a username");
        regPasswordField=new Components.StyledPasswordField("Choose a password");
        regConfirmField=new Components.StyledPasswordField("Confirm password");regErrorLabel=errLabel();
        Components.PrimaryButton btn=new Components.PrimaryButton("Create Account");
        btn.setMaximumSize(new Dimension(Integer.MAX_VALUE,46));btn.setAlignmentX(Component.LEFT_ALIGNMENT);
        btn.addActionListener(e->doRegister());
        for(JComponent c:new JComponent[]{regDisplayNameField,regUsernameField,regPasswordField,regConfirmField}){
            c.setMaximumSize(new Dimension(Integer.MAX_VALUE,AppTheme.INPUT_HEIGHT));c.setAlignmentX(Component.LEFT_ALIGNMENT);}
        regErrorLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        p.add(fLabel("Display Name"));p.add(Box.createVerticalStrut(5));p.add(regDisplayNameField);
        p.add(Box.createVerticalStrut(10));p.add(fLabel("Username"));p.add(Box.createVerticalStrut(5));p.add(regUsernameField);
        p.add(Box.createVerticalStrut(10));p.add(fLabel("Password"));p.add(Box.createVerticalStrut(5));p.add(regPasswordField);
        p.add(Box.createVerticalStrut(10));p.add(fLabel("Confirm Password"));p.add(Box.createVerticalStrut(5));p.add(regConfirmField);
        p.add(Box.createVerticalStrut(6));p.add(regErrorLabel);p.add(Box.createVerticalStrut(14));p.add(btn);return p;
    }
    private void doRegister(){
        String dn=regDisplayNameField.getText().trim(),un=regUsernameField.getText().trim();
        String pw=new String(regPasswordField.getPassword()),cf=new String(regConfirmField.getPassword());
        regErrorLabel.setText(" ");
        if(!pw.equals(cf)){showErr(regErrorLabel,"Passwords do not match.");return;}
        SwingWorker<User,Void> w=new SwingWorker<>(){
            protected User doInBackground() throws Exception{return userService.register(un,pw,dn);}
            protected void done(){try{openMain(get());}
                catch(Exception e){showErr(regErrorLabel,e.getCause()!=null?e.getCause().getMessage():e.getMessage());}}
        };w.execute();
    }
    private JPanel panel(){JPanel p=new JPanel();p.setLayout(new BoxLayout(p,BoxLayout.Y_AXIS));p.setOpaque(false);p.setBorder(new EmptyBorder(10,40,10,40));return p;}
    private JLabel fLabel(String t){JLabel l=new JLabel(t);l.setFont(new Font("Segoe UI",Font.BOLD,12));l.setForeground(AppTheme.TEXT_SECONDARY);l.setAlignmentX(Component.LEFT_ALIGNMENT);return l;}
    private JLabel errLabel(){JLabel l=new JLabel(" ");l.setFont(AppTheme.FONT_SMALL);l.setForeground(AppTheme.ERROR);return l;}
    private void showErr(JLabel l,String msg){l.setText(msg);}
    private void openMain(User user){dispose();SwingUtilities.invokeLater(()->new MainWindow(user));}
}
