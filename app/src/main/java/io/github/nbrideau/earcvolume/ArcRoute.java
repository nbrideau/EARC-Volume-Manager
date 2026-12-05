package io.github.nbrideau.earcvolume;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.List;

/**
    Finds the HDMI ARC/eARC output that media plays to, and names it for logs and storage.
    
    Review/Audit log:

    Dec 5 2026 nbrideau
    
    Notes:
    Why is is TYPE_HDMI_EARC hardcoded and AudioDeviceInfo.TYPE_HDMI_ARC not?
*/
final class ArcRoute {
    /**
     * {@link AudioDeviceInfo#TYPE_HDMI_EARC} arrived in API 31 (minSdk is 26). It's a
     * compile-time constant, so javac copies the value in and older Androids never look it up;
     * lint flags it anyway (InlinedApi). An older Android simply never reports this type.
     */
    @SuppressLint("InlinedApi")
    static final int TYPE_HDMI_EARC = AudioDeviceInfo.TYPE_HDMI_EARC;

    private ArcRoute() {}

    /** The ARC/eARC device media is routed to, or null if media isn't on ARC/eARC. */
    static AudioDeviceInfo current(AudioManager audio) {
        if (Build.VERSION.SDK_INT >= 33) {
            AudioAttributes media = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).build();
            List<AudioDeviceInfo> devs = audio.getAudioDevicesForAttributes(media);
            return find(devs.toArray(new AudioDeviceInfo[0]));
        }
        return find(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS));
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

    /** Identifies the amplifier link for per-device calibration. As stable as the TV makes it. */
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

    /** The device's address, or "" before Android 9, which has no {@code getAddress()}. */
    private static String address(AudioDeviceInfo d) {
        return Build.VERSION.SDK_INT >= 28 ? d.getAddress() : "";
    }

    /** The plain-Java view of an ARC output for {@link VolumeGuard}, or null. */
    static VolumeGuard.Arc arc(AudioDeviceInfo d) {
        return d == null ? null : new VolumeGuard.Arc(key(d), describe(d), isEarc(d));
    }
}
