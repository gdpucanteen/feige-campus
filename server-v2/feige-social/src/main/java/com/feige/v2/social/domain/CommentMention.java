package com.feige.v2.social.domain;

import com.feige.v2.kernel.id.PublicId;

/** Explicitly selected account and half-open UTF-16 offsets in the submitted body. */
public record CommentMention(PublicId userId, int start, int end) { }
