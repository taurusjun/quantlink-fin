# T-024 更新服务器 — 阶段证据

- 日期：2026-11-06
- 状态：DOING（8443 服务已起，云安全组未放行）

## 190 上已完成

- `/opt/quantlink-fin/updates/{releases,web}`
- 自签证书 `/etc/pki/tls/certs/quantlink-fin-update.crt`
- nginx `quantlink-fin-update.conf`，监听 8443 ssl
- `firewall-cmd` 已放行 8443
- 本机验证：`curl -k https://127.0.0.1:8443/health` -> `{"status":"UP",...}`

## 外部访问

- 101.43.54.190:8443 从本机 `nc` 超时
- 22 端口正常
- 判断：云厂商安全组未放行 8443，需要在控制台加规则

## 发布验证

```bash
bash tools/update-server/publish.sh 0.1.0 /tmp/quantlink-fin-0.1.0.txt
```

190 `latest.json` 与 `https://127.0.0.1:8443/latest.json` 均返回：

```json
{"version":"0.1.0","file":"releases/quantlink-fin-0.1.0.txt",...}
```

## 客户端

- Electron `update.ts` 读取 `latest.json`，比较版本并弹窗
- `QF_UPDATE_URL` 可覆盖默认地址

## 脚本

- `tools/update-server/install.sh`
- `tools/update-server/publish.sh`
