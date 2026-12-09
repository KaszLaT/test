package net.kdt.pojavlaunch.discord;

import android.util.Log;

import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.kdt.pojavlaunch.prefs.LauncherPreferences;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Discord Rich Presence for Evara Launcher.
 *
 * Speaks the Discord Gateway (v10) protocol directly: IDENTIFY with the
 * user's token, HEARTBEAT on the server-provided interval, RESUME across
 * reconnects, and PRESENCE updates for the launcher / in-game states.
 *
 * The connection lives on its own daemon thread and dies silently with the
 * process; nothing in the game pipeline ever waits on it.
 */
public final class DiscordRichPresence {

    public enum Status { DISABLED, NO_TOKEN, CONNECTING, CONNECTED, BAD_TOKEN, FAILED }

    private static final String TAG = "EvaraRPC";
    private static final long RECONNECT_MIN_MS = 2000L;
    private static final long RECONNECT_MAX_MS = 60000L;

    private static volatile boolean sWanted = false;
    private static volatile Status sStatus = Status.DISABLED;
    private static volatile String sToken = "";
    /** Serialized activity state so a fresh gateway session re-applies it. */
    private static volatile JsonObject sActivity;
    private static volatile GatewaySession sCurrentSession;

    private DiscordRichPresence() {}

    // ── Public API ────────────────────────────────────────────────────────

    /** Applies the user's preferences. Call on app start and after settings change. */
    public static void refresh() {
        boolean enabled = LauncherPreferences.PREF_DISCORD_RPC_ENABLED;
        String token = LauncherPreferences.PREF_DISCORD_RPC_TOKEN == null
                ? "" : LauncherPreferences.PREF_DISCORD_RPC_TOKEN.trim();
        if (!enabled || token.isEmpty()) {
            sWanted = false;
            sToken = "";
            sStatus = enabled ? Status.NO_TOKEN : Status.DISABLED;
            closeCurrentSession();
        } else {
            boolean tokenChanged = !token.equals(sToken);
            sToken = token;
            sWanted = true;
            if (sCurrentSession == null || tokenChanged) {
                if (tokenChanged) closeCurrentSession();
                startSession();
            }
        }
    }

    /** Presence shown while the launcher UI is in the foreground. */
    public static void onLauncherOpen() {
        setActivity(buildActivity("Evara Launcher", "Browsing the launcher", null));
    }

    /** Presence shown while a Minecraft instance is running. */
    public static void onGameStart(@Nullable String versionName) {
        setActivity(buildActivity("Minecraft", "Playing Minecraft: Java Edition", versionName));
    }

    public static Status getStatus() {
        return sStatus;
    }

    // ── Gateway session management ────────────────────────────────────────

    private static void startSession() {
        sStatus = Status.CONNECTING;
        Thread thread = new Thread(() -> {
            long backoff = RECONNECT_MIN_MS;
            while (sWanted) {
                GatewaySession session = new GatewaySession();
                sCurrentSession = session;
                session.run();
                sCurrentSession = null;
                if (!sWanted) break;
                // 4004 = authentication failure: retrying with the same token is pointless.
                if (session.mAuthFailed.get()) {
                    sStatus = Status.BAD_TOKEN;
                    return;
                }
                sStatus = Status.FAILED;
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException e) {
                    return;
                }
                backoff = Math.min(backoff * 2, RECONNECT_MAX_MS);
            }
        }, TAG);
        thread.setDaemon(true);
        thread.start();
    }

    private static void closeCurrentSession() {
        GatewaySession session = sCurrentSession;
        if (session != null) session.close();
    }

    private static void setActivity(JsonObject activity) {
        sActivity = activity;
        GatewaySession session = sCurrentSession;
        if (session != null) session.pushPresence();
    }

    private static JsonObject buildActivity(String name, String details, @Nullable String state) {
        JsonObject activity = new JsonObject();
        activity.addProperty("name", name);
        activity.addProperty("type", 0);
        activity.addProperty("details", details);
        if (state != null) activity.addProperty("state", state);
        JsonObject timestamps = new JsonObject();
        timestamps.addProperty("start", System.currentTimeMillis());
        activity.add("timestamps", timestamps);
        JsonObject assets = new JsonObject();
        assets.addProperty("large_text", "Evara Launcher");
        activity.add("assets", assets);
        return activity;
    }

    private static JsonObject presencePayload(JsonObject activity) {
        JsonObject d = new JsonObject();
        d.addProperty("since", 0);
        JsonArray activities = new JsonArray();
        if (activity != null) activities.add(activity);
        d.add("activities", activities);
        d.addProperty("status", "online");
        d.addProperty("afk", false);
        JsonObject payload = new JsonObject();
        payload.addProperty("op", 3);
        payload.add("d", d);
        return payload;
    }

    private static JsonObject identifyPayload(String token) {
        JsonObject properties = new JsonObject();
        properties.addProperty("os", "Android");
        properties.addProperty("browser", "Evara Launcher");
        properties.addProperty("device", "Evara Launcher");

        JsonObject d = new JsonObject();
        d.addProperty("token", token);
        d.addProperty("intents", 0);
        d.add("properties", properties);

        JsonObject payload = new JsonObject();
        payload.addProperty("op", 2);
        payload.add("d", d);
        return payload;
    }

    private static JsonObject resumePayload(String token, String sessionId, int seq) {
        JsonObject d = new JsonObject();
        d.addProperty("token", token);
        d.addProperty("session_id", sessionId);
        d.addProperty("seq", seq);
        JsonObject payload = new JsonObject();
        payload.addProperty("op", 6);
        payload.add("d", d);
        return payload;
    }

    private static JsonObject heartbeatPayload(int seq) {
        JsonObject d = new JsonObject();
        if (seq >= 0) d.addProperty("seq", seq);
        JsonObject payload = new JsonObject();
        payload.addProperty("op", 1);
        payload.add("d", seq >= 0 ? d : com.google.gson.JsonNull.INSTANCE);
        return payload;
    }

    /** One live gateway connection (identify → heartbeat → presence). */
    private static final class GatewaySession implements DiscordSocket.Listener {
        final AtomicBoolean mAuthFailed = new AtomicBoolean(false);
        private DiscordSocket mSocket;
        private volatile String mSessionId;
        private volatile int mLastSeq = -1;
        private volatile long mHeartbeatInterval = 41250L;
        private volatile boolean mReady = false;
        private ScheduledExecutorService mHeartbeat;

        void run() {
            try {
                mSocket = new DiscordSocket(this);
                mSocket.connect();
                mSocket.runLoop();
            } catch (Throwable t) {
                Log.w(TAG, "gateway session ended", t);
            } finally {
                stopHeartbeat();
            }
        }

        void close() {
            stopHeartbeat();
            DiscordSocket socket = mSocket;
            if (socket != null) socket.close();
        }

        void pushPresence() {
            if (mReady) send(presencePayload(sActivity));
        }

        private void send(JsonObject payload) {
            DiscordSocket socket = mSocket;
            if (socket == null) return;
            try {
                socket.sendText(payload.toString());
            } catch (Throwable t) {
                Log.w(TAG, "send failed", t);
            }
        }

        private void startHeartbeat() {
            mHeartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, TAG + "-heartbeat");
                t.setDaemon(true);
                return t;
            });
            mHeartbeat.scheduleAtFixedRate(() -> send(heartbeatPayload(mLastSeq)),
                    mHeartbeatInterval, mHeartbeatInterval, TimeUnit.MILLISECONDS);
        }

        private void stopHeartbeat() {
            ScheduledExecutorService heartbeat = mHeartbeat;
            mHeartbeat = null;
            if (heartbeat != null) heartbeat.shutdownNow();
        }

        @Override
        public void onOpen() {
            // HELLO arrives first; identification happens there.
        }

        @Override
        public void onMessage(String text) {
            try {
                JsonObject payload = JsonParser.parseString(text).getAsJsonObject();
                int op = payload.get("op").getAsInt();
                JsonObject d = payload.has("d") && payload.get("d").isJsonObject()
                        ? payload.getAsJsonObject("d") : null;
                switch (op) {
                    case 10: { // HELLO
                        if (d != null && d.has("heartbeat_interval")) {
                            mHeartbeatInterval = d.get("heartbeat_interval").getAsLong();
                        }
                        startHeartbeat();
                        if (mSessionId != null && mLastSeq >= 0) {
                            send(resumePayload(sToken, mSessionId, mLastSeq));
                        } else {
                            send(identifyPayload(sToken));
                        }
                        break;
                    }
                    case 0: { // DISPATCH
                        if (payload.has("s") && !payload.get("s").isJsonNull()) {
                            mLastSeq = payload.get("s").getAsInt();
                        }
                        if (d != null && payload.has("t") && !payload.get("t").isJsonNull()
                                && "READY".equals(payload.get("t").getAsString())) {
                            mSessionId = d.has("session_id") && !d.get("session_id").isJsonNull()
                                    ? d.get("session_id").getAsString() : null;
                            mReady = true;
                            sStatus = Status.CONNECTED;
                            pushPresence();
                        }
                        break;
                    }
                    case 1: // Server asks for an immediate heartbeat
                        send(heartbeatPayload(mLastSeq));
                        break;
                    case 7: // RECONNECT requested by the server
                        close();
                        break;
                    case 9: // INVALID_SESSION — drop resume state and re-identify
                        mSessionId = null;
                        mLastSeq = -1;
                        send(identifyPayload(sToken));
                        break;
                    default:
                        break;
                }
            } catch (Throwable t) {
                Log.w(TAG, "failed to handle gateway message", t);
            }
        }

        @Override
        public void onClose(int code, String reason) {
            Log.i(TAG, "gateway closed: " + code + " " + reason);
            if (code == 4004) mAuthFailed.set(true);
            stopHeartbeat();
        }

        @Override
        public void onFailure(Throwable t) {
            Log.w(TAG, "gateway failure", t);
            stopHeartbeat();
        }
    }
}
