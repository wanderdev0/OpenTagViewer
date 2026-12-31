package dev.wander.android.opentagviewer.widget;

import androidx.annotation.Nullable;

import java.util.Comparator;

import dev.wander.android.opentagviewer.python.AccessoryRequest;
import lombok.AllArgsConstructor;
import lombok.Getter;

/** A tag a run may ask Apple about. */
@Getter
@AllArgsConstructor
final class TagToAsk {

    /** Longest unasked first, never asked before all, so a run that is too short is made up for. */
    static final Comparator<TagToAsk> OLDEST_CHECKED_FIRST = Comparator.comparing(
            TagToAsk::getLastChecked, Comparator.nullsFirst(Comparator.naturalOrder()));

    private final AccessoryRequest request;
    /** On the phone's clock, or null if never. */
    @Nullable
    private final Long lastChecked;
    /** Ask for every key of the last seven days, because one ordinary request would leave a gap. */
    private final boolean wholeWeek;
}
