package org.dogcentral.droidport;

interface IPanel {
    boolean blank(IBinder owner) = 1;
    boolean restore() = 2;
    void destroy() = 16777114;
}
