package org.beFree.transaction;

/** Where a transaction entered the system. */
public enum Source {
    MANUAL,
    WHATSAPP,
    OPEN_BANKING,
    /** Written by an outside agent through the MCP endpoint. */
    MCP
}
