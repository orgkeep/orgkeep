package org.orgkeep.components.lock;

/**
 * What a lock protects. The declaration order is the acquisition order: a call that needs several locks takes them
 * ORG, then SEATS, then TEAM, then USER, then EXPOSED_KEYS, so two calls can never wait for each other.
 */
public enum ResourceType {
    ORG,
    SEATS,
    TEAM,
    USER,
    EXPOSED_KEYS
}
