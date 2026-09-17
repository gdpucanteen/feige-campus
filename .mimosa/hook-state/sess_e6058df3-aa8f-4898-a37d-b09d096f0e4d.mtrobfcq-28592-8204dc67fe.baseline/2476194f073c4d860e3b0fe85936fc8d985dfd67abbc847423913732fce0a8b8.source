package com.feige.service.domain.operation.service;

/** Command that copies an immutable revision into a new draft revision. */
public record PageTemplateRollbackCommand(
        Long id,
        Integer schoolId,
        Integer expectedVersion,
        Long targetRevisionId,
        String actorId
) {
}
