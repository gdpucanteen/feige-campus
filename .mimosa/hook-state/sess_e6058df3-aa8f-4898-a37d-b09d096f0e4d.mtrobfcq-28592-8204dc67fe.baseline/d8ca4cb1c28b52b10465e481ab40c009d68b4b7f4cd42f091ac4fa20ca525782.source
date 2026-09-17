package com.feige.service.domain.content.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.domain.content.entity.Vote;

import java.util.List;

public interface VoteService extends IService<Vote> {
    List<Vote> getVotesByContentId(String contentId);
    List<String> getVotedVoteIds(String contentId, String userId);
    void vote(String voteId, String userId);
    Vote createVote(String contentId, int isMultiple, String optionText, int deadlineDays);
}
