package dev.wander.android.opentagviewer.widget;

import lombok.Value;

/** Where a tag was, and when. */
@Value
class Position {
    long time;
    double latitude;
    double longitude;
}
