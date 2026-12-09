package com.linor.vn.getout.network;

import com.linor.vn.getout.model.Channel;
import java.io.BufferedReader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class M3uParser {

    private static final Pattern GROUP_PATTERN = Pattern.compile("group-title=\"([^\"]+)\"");
    private static final Pattern LOGO_PATTERN = Pattern.compile("tvg-logo=\"([^\"]+)\"");

    // Known bad / dead stream URLs or dead channels that cause errors
    private static final Set<String> DEAD_CHANNELS = new HashSet<>(Arrays.asList(
            "btv6", "on info tv", "sctv 4k", "lâm đồng fm97"
    ));

    public static List<Channel> parse(String m3uContent) {
        List<Channel> channels = new ArrayList<>();
        if (m3uContent == null || m3uContent.trim().isEmpty()) {
            return channels;
        }

        try (BufferedReader reader = new BufferedReader(new StringReader(m3uContent))) {
            String line;
            String currentName = null;
            String currentGroup = null;
            String currentLogo = null;
            String currentUserAgent = "";
            String currentReferer = "";

            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) {
                    continue;
                }

                if (line.startsWith("#EXTINF:")) {
                    Matcher groupMatcher = GROUP_PATTERN.matcher(line);
                    if (groupMatcher.find()) {
                        currentGroup = groupMatcher.group(1);
                    } else {
                        currentGroup = "Khác";
                    }

                    Matcher logoMatcher = LOGO_PATTERN.matcher(line);
                    if (logoMatcher.find()) {
                        currentLogo = logoMatcher.group(1);
                    } else {
                        currentLogo = "";
                    }

                    int commaIdx = line.lastIndexOf(',');
                    if (commaIdx >= 0 && commaIdx < line.length() - 1) {
                        currentName = line.substring(commaIdx + 1).trim();
                    } else {
                        currentName = "Kênh TV";
                    }
                } else if (line.startsWith("#EXTVLCOPT:http-user-agent=")) {
                    currentUserAgent = line.substring("#EXTVLCOPT:http-user-agent=".length()).trim();
                } else if (line.startsWith("#EXTVLCOPT:http-referrer=")) {
                    currentReferer = line.substring("#EXTVLCOPT:http-referrer=".length()).trim();
                } else if (line.startsWith("#EXTVLCOPT:http-referer=")) {
                    currentReferer = line.substring("#EXTVLCOPT:http-referer=".length()).trim();
                } else if (!line.startsWith("#")) {
                    if (currentName != null && (line.startsWith("http://") || line.startsWith("https://") || line.startsWith("rtmp://"))) {
                        String nameLower = currentName.toLowerCase(Locale.ROOT).trim();
                        if (!DEAD_CHANNELS.contains(nameLower)) {
                            Channel ch = new Channel(currentName, currentGroup, line, currentLogo, currentUserAgent);
                            ch.setReferer(currentReferer);
                            addKnownBackups(ch);
                            channels.add(ch);
                        }
                    }
                    currentName = null;
                    currentGroup = null;
                    currentLogo = null;
                    currentUserAgent = "";
                    currentReferer = "";
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }

        return channels;
    }

    private static void addKnownBackups(Channel ch) {
        String name = ch.getName().trim().toUpperCase(Locale.ROOT);
        if (name.equals("VTV1")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv1/master.m3u8");
        } else if (name.equals("VTV2")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv2/master.m3u8");
        } else if (name.equals("VTV3")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv3/master.m3u8");
        } else if (name.equals("VTV4")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv4/master.m3u8");
        } else if (name.equals("VTV5")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv5/master.m3u8");
        } else if (name.equals("VTV6") || name.contains("CẦN THƠ")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv6/master.m3u8");
        } else if (name.equals("VTV7")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv7/master.m3u8");
        } else if (name.equals("VTV8")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv8/master.m3u8");
        } else if (name.equals("VTV9")) {
            ch.addBackupUrl("https://vtvgolive-sctvdrm.vtvdigital.vn/manifest/vtv9/master.m3u8");
        }
    }
}
