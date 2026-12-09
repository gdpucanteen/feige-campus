package com.feige.v2.infrastructure.db.commerce;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.feige.v2.commerce.application.SecondhandCampusService;
import com.feige.v2.commerce.application.SecondhandCampusService.Campus;
import com.feige.v2.commerce.application.SecondhandCampusService.Directory;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.kernel.id.PublicId;
import org.jooq.DSLContext;

public final class JooqSecondhandCampusRepository implements SecondhandCampusService.Repository {
    private static final String DIRECTORY_TABLE = "secondhand_campus_directory";
    private static final String CAMPUS_TABLE = "secondhand_campus";
    private static final org.jooq.Table<?> DIRECTORY = table(name(DIRECTORY_TABLE));
    private static final org.jooq.Table<?> CAMPUSES = table(name(CAMPUS_TABLE));
    private static final org.jooq.Field<Long> DIRECTORY_TENANT = field(name(DIRECTORY_TABLE, "tenant_id"), Long.class);
    private static final org.jooq.Field<Long> VERSION = field(name(DIRECTORY_TABLE, "version"), Long.class);
    private static final org.jooq.Field<Long> TENANT = field(name(CAMPUS_TABLE, "tenant_id"), Long.class);
    private static final org.jooq.Field<byte[]> ID = field(name(CAMPUS_TABLE, "id"), byte[].class);
    private static final org.jooq.Field<String> NAME = field(name(CAMPUS_TABLE, "name"), String.class);
    private static final org.jooq.Field<Boolean> ENABLED = field(name(CAMPUS_TABLE, "enabled"), Boolean.class);

    private final DSLContext dsl;

    public JooqSecondhandCampusRepository(DSLContext dsl) {
        this.dsl = Objects.requireNonNull(dsl);
    }

    @Override
    public Directory read(long tenantId, boolean enabledOnly) {
        var join = TENANT.eq(DIRECTORY_TENANT);
        if (enabledOnly) join = join.and(ENABLED.isTrue());
        var rows = dsl.select(VERSION, ID, NAME, ENABLED).from(DIRECTORY).leftJoin(CAMPUSES).on(join)
                .where(DIRECTORY_TENANT.eq(tenantId)).orderBy(NAME.asc(), ID.asc()).fetch();
        if (rows.isEmpty()) return new Directory(0, List.of());
        return new Directory(rows.getFirst().value1(), rows.stream().filter(row -> row.value2() != null)
                .map(row -> campus(row.value2(), row.value3(), row.value4())).toList());
    }

    @Override
    public Optional<Campus> find(long tenantId, PublicId id, boolean forShare) {
        var query = dsl.select(ID, NAME, ENABLED).from(CAMPUSES)
                .where(TENANT.eq(tenantId).and(ID.eq(UuidBytes.toBytes(id.uuid()))));
        return (forShare ? query.forShare() : query)
                .fetchOptional(row -> campus(row.value1(), row.value2(), row.value3()));
    }

    @Override
    public boolean beginUpdate(long tenantId, long expectedVersion) {
        if (expectedVersion == 0) {
            try {
                return dsl.insertInto(DIRECTORY, DIRECTORY_TENANT, VERSION).values(tenantId, 1L).execute() == 1;
            } catch (org.jooq.exception.DataAccessException failure) {
                if (!com.feige.v2.infrastructure.db.DuplicateKeys.isDuplicateKey(failure)) throw failure;
                return false;
            }
        }
        return dsl.update(DIRECTORY).set(VERSION, expectedVersion + 1)
                .where(DIRECTORY_TENANT.eq(tenantId).and(VERSION.eq(expectedVersion))).execute() == 1;
    }

    @Override
    public void save(long tenantId, List<Campus> campuses) {
        for (Campus campus : campuses) {
            dsl.insertInto(CAMPUSES, TENANT, ID, NAME, ENABLED)
                    .values(tenantId, UuidBytes.toBytes(campus.id().uuid()), campus.name(), campus.enabled())
                    .onDuplicateKeyUpdate().set(NAME, campus.name()).set(ENABLED, campus.enabled()).execute();
        }
    }

    private static Campus campus(byte[] id, String name, boolean enabled) {
        return new Campus(new PublicId(UuidBytes.fromBytes(id)), name, enabled);
    }
}
