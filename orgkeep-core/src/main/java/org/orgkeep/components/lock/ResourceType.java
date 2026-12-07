package org.orgkeep.components.lock;

/**
 * What a lock protects. The declaration order is the acquisition order: a call that needs several locks takes them
 * TWO_FACTOR_REALM, then ORG, then SEATS, then TEAM, then USER, then ACCOUNT_ID, then EXPOSED_KEYS, so two calls can never wait for each other.
 */
public enum ResourceType {
    TWO_FACTOR_REALM,
    ORG,
    SEATS,
    TEAM,
    USER,
    ACCOUNT_ID,
    EXPOSED_KEYS
}
