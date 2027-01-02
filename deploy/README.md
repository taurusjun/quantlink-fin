# quantlink-fin 部署约束

## 禁止 systemd

`quantlink-fin` 不使用 systemd 管理进程。

- 不要安装、enable 或 start `deploy/*.service`、`deploy/*.timer`。
- 这些 unit 只保留作历史参考，不是受支持的部署入口。
- 长驻进程由部署方使用非 systemd 方式启动。
- 定时任务统一用 cron：190 装 `deploy/cron/quantlink-fin-shadow.cron` 到 `/etc/cron.d/quantlink-fin-shadow`。
- 各机器的目录、配置文件、定时任务、端口、迁移集中在 `docs/runbooks/deployment-config.md`。

## CTP SDK

CTP Adapter 从 `/opt/quantlink-fin/third_party/ctp/linux/lib` 加载
`libthost*.so`。部署前先安装仓库内 SDK：

```bash
sudo bash deploy/install-ctp-sdk.sh
```

默认安装到 `/opt/quantlink-fin/third_party/ctp/linux`；可用
`QF_INSTALL_ROOT` 覆盖安装根目录。
