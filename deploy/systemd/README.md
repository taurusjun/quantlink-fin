# systemd（禁用）

**`quantlink-fin` 禁止使用 systemd。**

本目录和 `deploy/*.service`、`deploy/*.timer` 只保留作历史参考：

- 不要安装到 `/etc/systemd/system`。
- 不要 `enable`、`start`、`restart`。
- 定时任务改用 cron，见 `deploy/cron/README.md`。
- 部署约束和 CTP SDK 安装见 `deploy/README.md`。
