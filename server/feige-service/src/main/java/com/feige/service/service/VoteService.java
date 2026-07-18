package com.feige.service.service;

import com.baomidou.mybatisplus.extension.service.IService;
import com.feige.service.entity.Vote;

import java.util.List;

public interface VoteService extends IService<Vote> {
    List<Vote> getVotesByContentId(String contentId);
    void vote(String voteId, String userId);
    Vote createVote(String contentId, int isMultiple, String optionText, int deadlineDays);
}
