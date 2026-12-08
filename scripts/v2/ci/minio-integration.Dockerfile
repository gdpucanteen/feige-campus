# CI-only: upstream container tags are no longer publicly distributed.
# Both official release binaries are statically linked and verified by the caller.
FROM scratch
COPY --chmod=0755 minio mc /usr/local/bin/
ENV PATH=/usr/local/bin
ENTRYPOINT ["/usr/local/bin/minio"]
CMD ["server", "/data"]
