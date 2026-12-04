package com.alaa.universe.panel;

import org.json.JSONObject;
import java.security.SecureRandom;

/** Blocking client: call off the UI thread. A single instance must own a store. */
public final class PanelClient {
    public interface Store { String read() throws Exception; void write(String value) throws Exception; default StablePanelIdentity stableIdentity() throws Exception { return null; } }
    public interface Transport { JSONObject call(String function, JSONObject request) throws Exception; }
    public interface Clock { long now(); }
    public interface Listener {
        void onConfig(JSONObject config);
        void onStopped(String reason);
    }
    private final Store store;
    private final Transport transport;
    private final Clock clock;
    private final SecureRandom random;
    private final Listener listener;
    private JSONObject state;
    private boolean freshDelivery;
    private long nextRecovery;
    private int recoveryAttempts;
    private static final class RecoveryUnavailable extends Exception {}
    private RecoveryUnavailable postponeRecovery(JSONObject reply) {
        long delay=1000L*(1L<<Math.min(++recoveryAttempts,8));
        long hint=reply==null?0:Math.min(86400L,Math.max(0L,reply.optLong("retry_after",0)))*1000L;
        nextRecovery=clock.now()+Math.max(delay,hint)+random.nextInt(1001);
        return new RecoveryUnavailable();
    }
    public synchronized boolean isFreshDelivery() { return freshDelivery; }
    public PanelClient(Store store, Transport transport, Clock clock, SecureRandom random, Listener listener) {
        this.store=store; this.transport=transport; this.clock=clock; this.random=random; this.listener=listener;
    }
    private static String hex(byte[] bytes, boolean upper) {
        StringBuilder s=new StringBuilder();
        for(byte b:bytes) s.append(String.format(java.util.Locale.ROOT,"%02x",b & 255));
        return upper?s.toString().toUpperCase(java.util.Locale.ROOT):s.toString();
    }
    private JSONObject fresh() throws Exception {
        byte[] code=new byte[6],token=new byte[32]; random.nextBytes(code); random.nextBytes(token);
        StablePanelIdentity stable=store.stableIdentity();
        return new JSONObject().put("code",stable==null?hex(code,true):stable.code).put("token",stable==null?hex(token,false):stable.token)
            .put("registered",false).put("everActive",false).put("pendingProof",false)
            .put("attempts",0).put("next",0);
    }
    private void save() throws Exception { store.write(state.toString()); }
    private void load() throws Exception {
        if(state!=null) return;
        String raw=store.read();
        JSONObject candidate;
        if(raw==null) {
            StablePanelIdentity stable=store.stableIdentity();
            if(stable!=null && clock.now()<nextRecovery) throw new RecoveryUnavailable();
            candidate=fresh();
            if(stable!=null) {
                JSONObject recovered;
                try { recovered=transport.call("recover_device_v1",new JSONObject()
                    .put("p_recovery_code",stable.code).put("p_recovery_token",stable.token));
                } catch(Exception unavailable) { throw postponeRecovery(null); }
                String status=recovered.optString("status");
                if("recovered".equals(status) && "universe".equals(recovered.optString("app_type"))
                    && recovered.optString("device_code").matches("[0-9A-F]{12}")) {
                    candidate.put("code",recovered.getString("device_code")).put("recoveryBound",true);
                } else if(!"not_found".equals(status)) { throw postponeRecovery(recovered); }
            }
        } else candidate=new JSONObject(raw);
        if(!candidate.getString("code").matches("[0-9A-F]{12}") ||
           !candidate.getString("token").matches("[0-9a-f]{64}") ||
           !candidate.has("everActive") || !candidate.has("pendingProof")) throw new Exception("identity");
        if(raw==null) store.write(candidate.toString()); // Nothing is exposed before durable storage.
        state=candidate;
        recoveryAttempts=0;nextRecovery=0;
    }
    /** Display code only. Never expose token through UI/logging. */
    public synchronized String displayCode() throws Exception { load(); return state.getString("code"); }
    private JSONObject request() throws Exception {
        return new JSONObject().put("p_device_code",state.getString("code"))
            .put("p_device_token",state.getString("token"));
    }
    private void stop(String reason) throws Exception {
        state.remove("cache"); state.put("blocked",reason); save(); listener.onStopped(reason);
    }
    private void defer(JSONObject response) throws Exception {
        int attempts=Math.min(16,state.optInt("attempts")+1);
        long base=Math.min(3600000L,1000L*(1L<<Math.min(attempts,11)));
        long seconds=response==null?0:response.optLong("retry_after",0);
        long wait=Math.max(base,Math.min(86400L,Math.max(0,seconds))*1000L);
        state.put("attempts",attempts).put("next",clock.now()+wait+random.nextInt(1001)); save();
    }
    private void resetBackoff(long interval) throws Exception { state.put("attempts",0).put("next",clock.now()+interval); save(); }
    private void validateResponse(JSONObject r) throws Exception {
        if(r.has("device_code")&&!state.getString("code").equals(r.getString("device_code"))) throw new Exception("mismatch");
        if(r.has("app_type")&&!"universe".equals(r.getString("app_type"))) throw new Exception("mismatch");
    }
    /** Cache-first, one refresh per call. Offline cache allowed for at most 24h and never past server expiry.
     * Denial is authoritative. Exceptions and secrets are deliberately never forwarded/logged.
     */
    public void open() { open(60000L); }
    public synchronized void open(long interval) {
        interval = Math.max(5000L, interval);
        try {
            load(); save(); // Reassert durability even after a previous write failure.
            JSONObject cached=state.optJSONObject("cache");
            long now=clock.now(), age=now-state.optLong("cachedAt");
            if(cached!=null && !state.has("blocked") && age>=0 && age<86400000L && notExpired(cached,now))
                listener.onConfig(new JSONObject(cached.toString()));
            else if(cached!=null) { state.remove("cache"); save(); listener.onStopped("cache_expired"); }
            if(now<state.optLong("next")) return;
            if(!state.optBoolean("registered")) {
                JSONObject r=transport.call("register_device_v2",request().put("p_app_type","universe").put("p_model","Android TV"));
                validateResponse(r);
                String status=r.getString("status");
                if("rate_limited".equals(status)) { defer(r); return; }
                if(!"registered".equals(status)) { stop("pairing_required"); defer(null); return; }
                state.put("registered",true); save();
            }
            StablePanelIdentity stable=store.stableIdentity();
            if(stable!=null && !state.optBoolean("recoveryBound")) {
                // Authenticated by this installation's EXISTING primary credential.
                JSONObject bound=transport.call("bind_device_recovery_v1",request()
                    .put("p_recovery_code",stable.code).put("p_recovery_token",stable.token));
                if(!"bound".equals(bound.optString("status"))) { defer(bound);return; }
                state.put("recoveryBound",true);save();
            }
            JSONObject r=transport.call("get_device_config_v2",request());
            if("unauthorized".equals(r.optString("status"))) {
                // An admin may have deleted this installation. Reassert ONLY the
                // same durable code/token, never rotate identity or claim a collision.
                stop("unauthorized");
                JSONObject registration=transport.call("register_device_v2",request()
                    .put("p_app_type","universe").put("p_model","Android TV"));
                validateResponse(registration);
                if("rate_limited".equals(registration.optString("status"))) { defer(registration); return; }
                if(!"registered".equals(registration.optString("status"))) { defer(null); return; }
                if(stable!=null) {
                    JSONObject rebound=transport.call("bind_device_recovery_v1",request()
                        .put("p_recovery_code",stable.code).put("p_recovery_token",stable.token));
                    if(!"bound".equals(rebound.optString("status"))) { state.put("recoveryBound",false);defer(rebound);return; }
                    state.put("recoveryBound",true);save();
                }
                r=transport.call("get_device_config_v2",request());
            }
            // Any active observation conservatively burns renewal permission before validation.
            if("active".equals(r.optString("status"))) {
                state.put("everActive",true).put("pendingProof",false); save();
                if(!r.has("device_code") || !r.has("app_type")) {
                    stop("invalid_config"); defer(null); return;
                }
            }
            try { validateResponse(r); } catch(Exception mismatch) { stop("invalid_config"); defer(null); return; }
            String status=r.getString("status");
            switch(status) {
                case "active":
                    if(!r.has("playlists") || r.getJSONArray("playlists").length()==0 || !notExpired(r,now)) {
                        stop("invalid_config"); defer(null); return;
                    }
                    state.put("everActive",true).put("pendingProof",false).put("cache",r).put("cachedAt",now);
                    state.remove("blocked"); resetBackoff(interval);
                    freshDelivery=true;
                    try { listener.onConfig(new JSONObject(r.toString())); } finally { freshDelivery=false; }
                    return;
                case "pending":
                    if(state.optBoolean("everActive")) { stop("pairing_required"); return; }
                    state.put("pendingProof",true); stop("pending");
                    // Pairing is interactive. Twelve polls/minute stay below the server's
                    // 30/minute device budget; active leases and failures keep their backoff.
                    state.put("attempts",0).put("next",clock.now()+5000L); save(); return;
                case "registration_expired":
                    stop(status);
                    // Server guarantees only never-activated, playlist-free registrations expire.
                    if(!state.optBoolean("everActive") && state.optBoolean("pendingProof")) {
                        state=fresh(); save(); defer(null); // next open registers the NEW durable identity.
                    }
                    return;
                case "rate_limited": defer(r); return;
                case "inactive": case "expired": case "unauthorized":
                    // Inactive is NOT proof of never activated.
                    state.put("pendingProof",false); stop(status); resetBackoff(interval); return;
                default: stop("pairing_required"); defer(null);
            }
        } catch(RecoveryUnavailable unavailable) {
            listener.onStopped("recovery_unavailable");
        } catch(Exception ignored) {
            try { if(state!=null) defer(null); } catch(Exception alsoIgnored) {}
            // A temporary network failure does not revoke a valid offline lease.
            JSONObject offline=state==null?null:state.optJSONObject("cache");
            long age=state==null?-1:clock.now()-state.optLong("cachedAt");
            if(offline==null || state.has("blocked") || age<0 || age>=86400000L || !notExpired(offline,clock.now()))
                listener.onStopped("refresh_unavailable");
        }
    }
    public synchronized long leaseRemainingMillis() {
        if(state==null || state.optJSONObject("cache")==null || state.has("blocked")) return 0;
        JSONObject c=state.optJSONObject("cache");
        long now=clock.now(),age=now-state.optLong("cachedAt");
        if(age<0 || !notExpired(c,now)) return 0;
        long remaining=86400000L-age;
        // Binary search uses the same strict parser/expiry semantics as open().
        long low=0,high=Math.max(0,remaining);
        while(low<high) { long mid=low+(high-low+1)/2; if(notExpired(c,now+mid)) low=mid; else high=mid-1; }
        return low;
    }
    /** No network and no callback with credentials. Called by foreground playback lease timer. */
    public synchronized boolean enforceLease() {
        try {
            if(state==null)return false;
            JSONObject cache=state.optJSONObject("cache");
            long age=clock.now()-state.optLong("cachedAt");
            if(cache!=null && !state.has("blocked") && age>=0 && age<86400000L && notExpired(cache,clock.now())) return true;
            if(cache!=null) stop("cache_expired");
        } catch(Exception ignored) { listener.onStopped("refresh_unavailable"); }
        return false;
    }
    private static boolean notExpired(JSONObject r,long now) {
        if(r.isNull("expires_at")) return true;
        try {
            // API23-safe ISO parser (no java.time desugaring required).
            String text=r.getString("expires_at").replace("Z","+00:00");
            java.util.regex.Matcher m=java.util.regex.Pattern.compile(
                "^(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})(?:\\.\\d+)?([+-]\\d{2}):(\\d{2})$").matcher(text);
            if(!m.matches()) return false;
            java.text.SimpleDateFormat f=new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ",java.util.Locale.US);
            f.setLenient(false);
            return f.parse(m.group(1)+m.group(2)+m.group(3)).getTime()>now;
        } catch(Exception ignored) { return false; }
    }
}
