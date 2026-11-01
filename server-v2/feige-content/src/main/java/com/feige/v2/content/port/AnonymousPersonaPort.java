package com.feige.v2.content.port;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.feige.v2.kernel.anon.AnonymousPersona;
import com.feige.v2.kernel.id.PublicId;

/**
 * 内容行匿名 persona（帖主身份）存取端口（V138，执行文档 §4.1/D1/D4/D10）。
 *
 * <p>persona = 匿名展示昵称（{@code anon_alias}）+ 预设头像 key（{@code anon_avatar_key}），
 * 服务端确定性派生、客户端不可选；列值为 NULL = 未分配（存量行读侧按 pseudonymId 派生兜底，D10）。
 * content 域只经本端口触碰 persona 事实，列的物理形状留在基础设施层。
 */
public interface AnonymousPersonaPort {

    /**
     * 内容行的匿名 persona（帖主身份）：读存量列，缺列时按存量 pseudonymId 确定性派生兜底
     * （执行文档 D10），非匿名或未分配时 absent。同一存量行永远派生同一身份（读侧不落库、幂等）。
     */
    Optional<AnonymousPersona> personaOfContent(PublicId contentId);

    /**
     * 批量：feed 列表一次 IN 查询。key=contentId。匿名且 persona 可得才入 map。
     * 入参中的缺失/非匿名行静默缺席，绝不抛错打断整页渲染。
     */
    Map<PublicId, AnonymousPersona> personasOfContents(List<PublicId> contentIds);

    /**
     * 帖主 persona 分配：{@code UPDATE content SET anon_alias=?, anon_avatar_key=? WHERE id=? AND anon_alias IS NULL}。
     *
     * <p>幂等语义（V138 列 NULL=未分配）：只写未分配行，二次 assign / 重发布 / 匿名开关切换后
     * 复用原 persona，绝不覆盖已固化身份——改掉已展示给读者的匿名身份等于身份漂移事故。
     */
    void assign(PublicId contentId, AnonymousPersona persona);
}
