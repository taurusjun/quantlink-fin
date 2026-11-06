# Update server

- 初始部署在 190:8443
- 目录：`/srv/quantlink-fin/updates`
- 自签证书；防火墙仅允许办公网/VPN
- 客户端 baseUrl 由 Control Plane 下发
- 工具：`publish.sh` / `verify.sh` / `migrate.sh`
