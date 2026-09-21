# 把 my.cnf 烘进镜像，而不是 bind mount 进去
#
# 为什么不用挂载：Docker Desktop（Windows 宿主机）的 bind mount 文件在容器里是
# /etc/mysql/conf.d/my.cnf mode 0777，而 mysqld 对"world-writable 的选项文件"直接
# 报 `[Warning] World-writable config file '...' is ignored.` —— 整个 V2 的耐久性配置
# （gtid_mode / log_bin / double-1 / utf8mb4 / max_connections / 慢查询）会**静默不生效**。
# 本机实测：容器起来后 @@gtid_mode=OFF、@@max_connections=151（都是默认值，不是 my.cnf 里的 ON/200）。
# 烘进镜像并 chmod 0644 后，Linux 生产与本机 Windows 开发得到同一份配置、同一套生效结果。
FROM mysql:8.4

# 构建上下文是仓库根（compose 里 context: ..），所以路径要带 docker-v2/ 前缀
ARG CONF_SUBDIR=docker-v2/mysql/conf.d
COPY ${CONF_SUBDIR}/my.cnf /etc/mysql/conf.d/my.cnf
RUN chmod 0644 /etc/mysql/conf.d/my.cnf && ls -l /etc/mysql/conf.d/my.cnf
