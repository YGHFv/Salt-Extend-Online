package io.github.yghfv.saltneri.plugin;

import com.xuncorp.spw.workshop.api.PlaybackExtensionPoint;
import io.github.yghfv.saltneri.plugin.host.OnlineLyrics;

/** PF4J registration is explicit in META-INF/extensions.idx for both build paths. */
@org.pf4j.Extension
public final class OnlineLyricsExtension implements PlaybackExtensionPoint {
    // Leave the before phase available to observers such as Steam rich presence.
    // Salt stops iterating providers as soon as one supplies non-null lyrics.
    @Override public String onAfterLoadLyrics(MediaItem item) {
        return item==null ? null : OnlineLyrics.load(item.getId(),item.getPath());
    }
}
