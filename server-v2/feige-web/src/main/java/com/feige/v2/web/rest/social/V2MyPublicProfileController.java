package com.feige.v2.web.rest.social;

import com.feige.v2.identity.application.PublicProfileApplicationService;
import com.feige.v2.kernel.error.ErrorCode;
import com.feige.v2.web.security.V2Requests;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 本人公开名片读取与展示名编辑。身份、学校和认证事实均由服务端身份上下文维护。 */
@RestController
@RequestMapping("/api/v2/users/me/public-profile")
public class V2MyPublicProfileController {
    private final PublicProfileApplicationService profiles;

    public V2MyPublicProfileController(PublicProfileApplicationService profiles) {
        this.profiles = profiles;
    }

    @GetMapping
    public PublicProfileView current(HttpServletRequest request) {
        return view(profiles.current(V2Requests.tenant(request)));
    }

    public record UpdateRequest(@NotBlank @Size(max = 32) String displayName,
                                @NotNull @Positive Long expectedVersion) {
    }

    @PutMapping
    public PublicProfileView update(@RequestBody @Valid UpdateRequest body, HttpServletRequest request) {
        var key = V2Requests.idempotencyKey(request);
        if (key == null) {
            throw ErrorCode.VALIDATION_FAILED.of("编辑公开资料必须携带 Idempotency-Key 头");
        }
        var result = profiles.update(V2Requests.tenant(request), new PublicProfileApplicationService.Update(
                body.displayName(), body.expectedVersion(), key));
        return view(result);
    }

    public record PublicProfileView(String userId, String displayName, long version) {
    }

    private static PublicProfileView view(PublicProfileApplicationService.PublicProfile profile) {
        return new PublicProfileView(profile.userId().value(), profile.displayName(), profile.version());
    }
}
