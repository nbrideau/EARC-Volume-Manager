package io.github.nbrideau.earcvolume;

import android.media.AudioAttributes;
import android.media.AudioDescriptor;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioProfile;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
    Finds the HDMI ARC/eARC output that media plays to, and names it for logs and storage.
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Why is is TYPE_HDMI_EARC hardcoded and AudioDeviceInfo.TYPE_HDMI_ARC not?
*/
final class ArcRoute {
    /** {@link AudioDeviceInfo#TYPE_HDMI_EARC} (API 31; minSdk 33 has it). */
    static final int TYPE_HDMI_EARC = AudioDeviceInfo.TYPE_HDMI_EARC;

    private ArcRoute() {}

    /**
     * The ARC/eARC device media is routed to, or null if media isn't on ARC/eARC. The route,
     * not the list of connected outputs: an amplifier on ARC stays listed while the TV
     * speakers play, and the app must never press their volume (U12). This is why minSdk is
     * 33 (Android 13).
     */
    static AudioDeviceInfo current(AudioManager audio) {
        AudioAttributes media = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).build();
        List<AudioDeviceInfo> devs = audio.getAudioDevicesForAttributes(media);
        return find(devs.toArray(new AudioDeviceInfo[0]));
    }


    static AudioDeviceInfo find(AudioDeviceInfo[] devices) {
        for (AudioDeviceInfo d : devices) {
            if (isArc(d)) return d;
        }
        return null;
    }

    static boolean isArc(AudioDeviceInfo d) {
        int t = d.getType();
        return t == AudioDeviceInfo.TYPE_HDMI_ARC || t == TYPE_HDMI_EARC;
    }

    static boolean isEarc(AudioDeviceInfo d) {
        return d.getType() == TYPE_HDMI_EARC;
    }

    /**
     * Identifies the amplifier link for calibration. In practice the TV's port, not the amp:
     * the product name is the TV's own and the address is empty here. See {@link #amp}.
     */
    static String key(AudioDeviceInfo d) {
        return (isEarc(d) ? "earc" : "arc") + "|" + d.getProductName() + "|" + address(d);
    }

    /** For the event log and the status screen, e.g. {@code ARC "Soundbar" id=10}. */
    static String describe(AudioDeviceInfo d) {
        if (d == null) return "none";
        String addr = address(d);
        return (isEarc(d) ? "eARC" : "ARC") + " \"" + d.getProductName() + "\""
                + (addr == null || addr.isEmpty() ? "" : " addr=" + addr) + " id=" + d.getId();
    }

    private static String address(AudioDeviceInfo d) {
        return d.getAddress();
    }

    /**
     * The amplifier itself, from what it tells the TV: its Short Audio Descriptors (the
     * formats it accepts, reported over CEC), e.g. {@code sad:0a7f07}. Falls back to the
     * audio profiles built from them. Null until the amp has reported, which can be a moment
     * after the ARC device appears. Amps that accept the same formats look the same: this
     * tells a soundbar from a stereo DAC, not one stereo DAC from another.
     */
    static String amp(AudioDeviceInfo d) {
        // A set: the TV asks for descriptors in batches and an amp may answer each with the
        // same one (the PS100 does, four times), so the count isn't part of the identity.
        Set<String> parts = new TreeSet<>();
        for (AudioDescriptor a : d.getAudioDescriptors()) {
            StringBuilder hex = new StringBuilder();
            for (byte b : a.getDescriptor()) hex.append(String.format(Locale.ROOT, "%02x", b));
            if (hex.length() > 0) parts.add(hex.toString());
        }
        String kind = "sad:";
        if (parts.isEmpty()) {
            kind = "profiles:";
            for (AudioProfile p : d.getAudioProfiles()) {
                int[] rates = p.getSampleRates().clone();
                int[] masks = p.getChannelMasks().clone();
                Arrays.sort(rates);
                Arrays.sort(masks);
                if (rates.length == 0 && masks.length == 0) continue; // a "dynamic" placeholder
                parts.add(p.getFormat() + "/" + join(rates) + "/" + join(masks));
            }
        }
        if (parts.isEmpty()) return null;
        return kind + String.join(",", parts);
    }

    private static String join(int[] v) {
        StringBuilder s = new StringBuilder();
        for (int x : v) s.append(s.length() == 0 ? "" : "+").append(Integer.toHexString(x));
        return s.toString();
    }

    /** The plain-Java view of an ARC output for {@link VolumeGuard}, or null. */
    static VolumeGuard.Arc arc(AudioDeviceInfo d) {
        return d == null ? null : new VolumeGuard.Arc(key(d), describe(d), isEarc(d), amp(d));
    }
}
