package com.feige.v2.infrastructure.db.commerce;

import com.feige.v2.commerce.domain.trade.SecondhandListing;
import com.feige.v2.commerce.port.SecondhandOrderListingSnapshotRepository;
import com.feige.v2.infrastructure.db.UuidBytes;
import com.feige.v2.infrastructure.security.AesGcmCipher;
import com.feige.v2.kernel.id.PublicId;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.Table;

import static org.jooq.impl.DSL.field;
import static org.jooq.impl.DSL.name;
import static org.jooq.impl.DSL.table;

public final class JooqSecondhandOrderListingSnapshotRepository implements SecondhandOrderListingSnapshotRepository {
    private static final Table<?> SNAPSHOT = table(name("secondhand_order_listing_snapshot"));
    private static final Table<?> IMAGES = table(name("secondhand_order_listing_snapshot_image"));
    private static final Table<?> MEDIA = table(name("media_object"));
    private static final Field<Long> TENANT_ID = field(name("tenant_id"), Long.class);
    private static final Field<byte[]> ORDER_ID = field(name("order_id"), byte[].class);
    private static final Field<Long> LISTING_VERSION = field(name("listing_version"), Long.class);
    private static final Field<byte[]> DESCRIPTION = field(name("description_ciphertext"), byte[].class);
    private static final Field<byte[]> DISCLOSURE = field(name("disclosure_ciphertext"), byte[].class);
    private static final Field<String> CONDITION = field(name("condition_level"), String.class);
    private static final Field<String> CATEGORY = field(name("category"), String.class);
    private static final Field<Byte> IMAGE_COUNT = field(name("image_count"), Byte.class);
    private static final Field<LocalDateTime> IMAGE_RELEASE_AFTER =
            field(name("image_release_after"), LocalDateTime.class);
    private static final Field<Byte> POSITION = field(name("position"), Byte.class);
    private static final Field<byte[]> MEDIA_ID = field(name("media_id"), byte[].class);
    private static final Field<byte[]> ID = field(name("id"), byte[].class);
    private static final Field<byte[]> OWNER_ID = field(name("owner_id"), byte[].class);
    private static final Field<LocalDateTime> DELETED_AT = field(name("deleted_at"), LocalDateTime.class);
    private static final Field<byte[]> DELETE_LEASE = field(name("delete_lease_token"), byte[].class);
    private static final Field<String> MIME = field(name("mime_type"), String.class);
    private static final Field<String> PURPOSE = field(name("upload_purpose"), String.class);
    private static final Field<String> MODERATION = field(name("moderation_state"), String.class);
    private static final Field<Boolean> QUARANTINE = field(name("quarantine"), Boolean.class);

    private final DSLContext dsl;
    private final AesGcmCipher cipher;

    public JooqSecondhandOrderListingSnapshotRepository(DSLContext dsl, AesGcmCipher cipher) {
        this.dsl = Objects.requireNonNull(dsl, "dsl");
        this.cipher = Objects.requireNonNull(cipher, "cipher");
    }

    @Override
    public void freeze(PublicId orderId, SecondhandListing listing) {
        freeze(orderId, listing, Optional.empty());
    }

    @Override
    public void freeze(PublicId orderId, SecondhandListing listing, Optional<java.time.Instant> releaseAfter) {
        byte[] order = bytes(orderId);
        List<PublicId> mediaIds = listing.mediaIds();
        Set<PublicId> eligible = lockEligibleImages(listing);
        dsl.insertInto(SNAPSHOT, TENANT_ID, ORDER_ID, LISTING_VERSION, DESCRIPTION, CONDITION, CATEGORY, IMAGE_COUNT,
                        DISCLOSURE, IMAGE_RELEASE_AFTER)
                .values(listing.tenantId(), order, listing.version(),
                        cipher.encrypt(listing.description().getBytes(StandardCharsets.UTF_8),
                                aad(listing.tenantId(), orderId)),
                        listing.conditionLevel().name(), listing.category(), (byte) mediaIds.size(),
                        ListingDisclosureCodec.encrypt(listing.categoryDisclosure(), cipher,
                                disclosureAad(listing.tenantId(), orderId)),
                        releaseAfter.map(JooqSecondhandOrderListingSnapshotRepository::utc).orElse(null))
                .execute();
        if (eligible.isEmpty()) return;
        var insert = dsl.insertInto(IMAGES, TENANT_ID, ORDER_ID, POSITION, MEDIA_ID);
        for (int position = 0; position < mediaIds.size(); position++) {
            PublicId id = mediaIds.get(position);
            if (eligible.contains(id)) {
                insert = insert.values(listing.tenantId(), order, (byte) position, bytes(id));
            }
        }
        insert.execute();
    }

    @Override
    public Optional<String> findCategory(long tenantId, PublicId orderId) {
        return dsl.select(CATEGORY).from(SNAPSHOT)
                .where(TENANT_ID.eq(tenantId).and(ORDER_ID.eq(bytes(orderId))))
                .fetchOptional().map(row -> row.value1());
    }

    @Override
    public Optional<Snapshot> find(long tenantId, PublicId orderId) {
        var scope = TENANT_ID.eq(tenantId).and(ORDER_ID.eq(bytes(orderId)));
        return dsl.select(LISTING_VERSION, DESCRIPTION, CONDITION, CATEGORY, IMAGE_COUNT, DISCLOSURE).from(SNAPSHOT)
                .where(scope)
                .fetchOptional(row -> {
                    var images = row.value5() == 0 ? List.<org.jooq.Record2<byte[], Byte>>of()
                            : dsl.select(MEDIA_ID, POSITION).from(IMAGES).where(scope).orderBy(POSITION).fetch();
                    return new Snapshot(row.value1(), cipher.decryptToText(row.value2(), aad(tenantId, orderId)),
                            SecondhandListing.ConditionLevel.valueOf(row.value3()), row.value4(), row.value5(),
                            images.stream().map(image -> publicId(image.value1())).toList(),
                            images.stream().map(image -> image.value2().intValue()).toList(),
                            ListingDisclosureCodec.decrypt(row.value6(), cipher, disclosureAad(tenantId, orderId)));
                });
    }

    private Set<PublicId> lockEligibleImages(SecondhandListing listing) {
        if (listing.mediaIds().isEmpty()) return Set.of();
        // Share locks serialize the archival reference with the media deletion claim.
        return Set.copyOf(dsl.select(ID).from(MEDIA)
                .where(ID.in(listing.mediaIds().stream().map(JooqSecondhandOrderListingSnapshotRepository::bytes)
                        .toList()))
                .and(TENANT_ID.eq(listing.tenantId()).and(OWNER_ID.eq(bytes(listing.sellerId()))))
                .and(DELETED_AT.isNull()).and(DELETE_LEASE.isNull())
                .and(MODERATION.eq("APPROVED")).and(QUARANTINE.isFalse()).and(MIME.like("image/%"))
                .and(PURPOSE.isNull().or(PURPOSE.eq("CONTENT_IMAGE")))
                .orderBy(ID)
                .forShare()
                .fetch(row -> publicId(row.value1())));
    }

    private static String aad(long tenantId, PublicId orderId) {
        return "secondhand-order-listing:" + tenantId + ":" + orderId.value();
    }

    private static String disclosureAad(long tenantId, PublicId orderId) {
        return "secondhand-order-disclosure:" + tenantId + ":" + orderId.value();
    }

    private static byte[] bytes(PublicId id) {
        return UuidBytes.toBytes(id.uuid());
    }

    private static LocalDateTime utc(java.time.Instant instant) {
        return LocalDateTime.ofInstant(instant, java.time.ZoneOffset.UTC);
    }

    private static PublicId publicId(byte[] id) {
        return PublicId.of(UuidBytes.fromBytes(id));
    }
}
