package com.alaa.universe.panel;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Scoped device identity. Neither the source Android ID nor the token may be logged. */
public final class StablePanelIdentity {
    public final String code, token;
    private StablePanelIdentity(String code, String token) { this.code=code; this.token=token; }
    public static StablePanelIdentity fromAndroidId(String id) throws Exception {
        if(id==null || !id.matches("(?i)[0-9a-f]{16}") || id.equalsIgnoreCase("9774d56d682e549c") || id.equals("0000000000000000"))
            throw new IllegalArgumentException("Device identity unavailable");
        String source=id.toLowerCase(Locale.ROOT);
        return new StablePanelIdentity(digest("universe.panel.code.v1",source).substring(0,12).toUpperCase(Locale.ROOT),
            digest("universe.panel.token.v1",source));
    }
    private static String digest(String domain,String source) throws Exception {
        byte[] bytes=MessageDigest.getInstance("SHA-256").digest((domain+"\u0000"+source).getBytes(StandardCharsets.UTF_8));
        StringBuilder result=new StringBuilder();
        for(byte b:bytes) result.append(String.format(Locale.ROOT,"%02x",b & 255));
        return result.toString();
    }
}
