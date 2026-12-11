package org.orgkeep.api.model;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

/**
 * An enable or disable of an organisation that is queued, running, or stopped on a failure. The organisation answers
 * with it until the operation ends; an organisation without one has a null "operation".
 *
 * @param type      the target of the operation
 * @param startedAt epoch seconds, when the operation was recorded (or resumed after a failure)
 * @param done      members processed so far, null while the operation is queued (this instance does not run it yet).
 *                  Kept in memory: it restarts from 0 after a restart of the core
 * @param total     members to process, null until they are listed
 * @param failed    true when the core gave up: the operation stays until a new call to enable or disable
 * @param failedAt  epoch seconds, only when failed
 * @param error     only when failed
 */
public record OrgOperation(
    OrgOperationType type,
    long startedAt,
    @Schema(nullable = true) Integer done,
    @Schema(nullable = true) Integer total,
    boolean failed,
    @Schema(nullable = true) Long failedAt,
    @Schema(nullable = true) OrgOperationError error){ }
