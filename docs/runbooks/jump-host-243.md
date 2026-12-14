# 把 server243 配成 SSH 跳板（给 243 上的 agent 执行）

目的：pc117 能通过 243 登录 190，用来部署和排障。
本文由 **243 上的 agent** 执行；每一步都有验收命令。

> **这不是 VPN。** 只在 243 上启用 OpenSSH Server、加一条防火墙规则；
> pc117 只多一个 `~/.ssh/config` 条目和一条出站 TCP 连接。不装虚拟网卡、
> 不改默认路由、不设系统代理。

---

## 0. 前置与安全边界

| 项 | 要求 |
|---|---|
| 认证 | **只允许公钥**，`PasswordAuthentication no` |
| 来源 | 243 的 22 端口只对 **pc117 的出口 IP** 放行（不要 0.0.0.0/0） |
| 账号 | 243 上用**专用非管理员账号**（如 `qfops`）做跳板，不用 Administrator |
| 转发 | **禁止 agent forwarding**（`AllowAgentForwarding no`），不把 pc117 的私钥带到公网主机 |
| 到 190 | 243 → 190 用**专用密钥**，不要复用 243 登录 pc117 的密钥 |

pc117 的出口 IP 让使用者在 pc117 上跑一次 `curl -s https://ifconfig.me` 得到，
或看 243 上 sshd 首次连接日志的来源地址。

---

## 1. 243：安装 OpenSSH Server

管理员 PowerShell：

```powershell
Add-WindowsCapability -Online -Name OpenSSH.Server~~~~0.0.1.0
Set-Service -Name sshd -StartupType Automatic
Start-Service sshd
Get-Service sshd | Select-Object Status,StartType
ssh -V
```

验收：`Status=Running`、`StartType=Automatic`，`ssh -V` 能输出版本（客户端默认已装）。

## 2. 243：建跳板账号与授权

```powershell
$user = "qfops"
if (-not (Get-LocalUser -Name $user -ErrorAction SilentlyContinue)) {
    $pw = Read-Host -AsSecureString "initial password for $user (will be disabled for login)"
    New-LocalUser -Name $user -Password $pw -FullName "SSH jump host" -Description "pc117 -> 243 -> 190"
}
# 普通用户即可；不要加入 Administrators
Add-LocalGroupMember -Group "Users" -Member $user -ErrorAction SilentlyContinue

$dir = "C:\Users\$user\.ssh"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
# pc117 的公钥（见 §5，整行粘贴）
$pub = 'ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIKl74kN57ZXawFBtkQPS/UNofQH/h80EQa0SiN1ZHOd1 pc117->243 jump 20261214'
Set-Content -Path "$dir\authorized_keys" -Value $pub -Encoding ascii

# Windows OpenSSH 对 authorized_keys 的 ACL 很挑：只有该用户和 SYSTEM 可读
icacls "$dir\authorized_keys" /inheritance:r /grant "${user}:F" /grant "SYSTEM:F"
icacls "$dir" /inheritance:r /grant "${user}:F" /grant "SYSTEM:F"
```

> **坑**：如果账号在 **Administrators** 组里，Windows 的 sshd 会忽略
> `%USERPROFILE%\.ssh\authorized_keys`，改读
> `C:\ProgramData\ssh\administrators_authorized_keys`（同样要收紧 ACL）。
> 本文用普通用户，走前者。

## 3. 243：sshd 加固

编辑 `C:\ProgramData\ssh\sshd_config`（保留原有内容，追加/修改以下项）：

```text
PubkeyAuthentication yes
PasswordAuthentication no
PermitEmptyPasswords no
AllowAgentForwarding no
AllowTcpForwarding yes
PermitOpen 101.43.54.190:22
MaxStartups 30:60:100
LoginGraceTime 20
```

```powershell
Restart-Service sshd
sshd -T | Select-String -Pattern 'passwordauthentication|permitopen|allowtcpforwarding|maxstartups'
```

`PermitOpen` 把跳板限制成**只能转发到 190:22**，即使密钥泄露也不能把它当通用出口。

## 4. 243：防火墙只放行 pc117

```powershell
$pc117 = "<pc117 出口 IP>"     # 见 §0
New-NetFirewallRule -DisplayName "OpenSSH jump from pc117" -Direction Inbound `
  -Protocol TCP -LocalPort 22 -RemoteAddress $pc117 -Action Allow
# 如果系统默认已有 0.0.0.0/0 的 22 规则，禁用它
Get-NetFirewallRule -DisplayName "OpenSSH-Server-In-TCP" -ErrorAction SilentlyContinue |
  Set-NetFirewallRule -Enabled False
Get-NetFirewallRule -DisplayName "OpenSSH jump from pc117" | Get-NetFirewallAddressFilter
```

## 5. 243 → 190：专用密钥与免密

```powershell
ssh-keygen -t ed25519 -N '""' -C "243->190" -f $env:USERPROFILE\.ssh\id_ed25519_190
Get-Content $env:USERPROFILE\.ssh\id_ed25519_190.pub
```

把输出的公钥追加到 190 的 `~/.ssh/authorized_keys`（用 243 现有的 190 访问方式执行，
或让有 190 控制台权限的人贴一次）：

```bash
# 在 190 上
mkdir -p ~/.ssh && chmod 700 ~/.ssh
echo '<243 的公钥>' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys
```

验收（在 243 上）：

```powershell
ssh -i $env:USERPROFILE\.ssh\id_ed25519_190 -o BatchMode=yes -o ConnectTimeout=8 root@101.43.54.190 "hostname; uptime"
```

## 6. 190：安装 pc117 的公钥（让 ProxyJump 能端到端认证）

`ProxyJump` 只转发 TCP，**认证是 pc117 ↔ 190 端到端完成的**，所以 190 必须认识
pc117 的这把钥匙。由 243 代为安装：

```powershell
# 在 243 上执行；把 pc117 的公钥写进 190
$pub190 = 'ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIEdWQV0CuBAsgv2VSGCc39gxPU2BvECT9F48Se39OQbG pc117->190 jump 20261214'
ssh -i $env:USERPROFILE\.ssh\id_ed25519_190 root@101.43.54.190 `
  "mkdir -p ~/.ssh && chmod 700 ~/.ssh && echo '$pub190' >> ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys && wc -l ~/.ssh/authorized_keys"
```

验收：最后一行打印 190 上 `authorized_keys` 的行数，且包含 pc117 那把（注释
`pc117->190 jump`）。

## 7. 190：确认 22 端口本身是健康的

pc117 之前的表现是“TCP 能连、SSH 横幅不来”。在 190 上：

```bash
sshd -T 2>/dev/null | grep -iE 'maxstartups|maxsessions|logingracetime'
ss -ltnp 'sport = :22'
pgrep -c sshd
ss -tn '( sport = :22 )' | awk 'NR>1{print $1}' | sort | uniq -c
```

- 第二条没有 `LISTEN` → 前面有端口转发/LB，sshd 不是直接监听；
- 第四条的 `SYN-RECV`/`ESTAB` 很多而 `pgrep -c sshd` 很小 → pre-auth 被占满
  （公网扫描常见），把 `MaxStartups` 调成 `30:60:100`、`LoginGraceTime 20`；
- 调完 `sshd -t && systemctl restart sshd`。

## 8. pc117：`~/.ssh/config`

```sshconfig
Host qf-243
    HostName 58.211.240.243
    User qfops
    Port 22
    IdentityFile ~/.ssh/id_ed25519_qf243
    IdentitiesOnly yes

Host qf-190
    HostName 101.43.54.190
    User root
    IdentityFile ~/.ssh/id_ed25519_qf190
    IdentitiesOnly yes
    ProxyJump qf-243
    ServerAliveInterval 30
```

验收（pc117）：

```bash
ssh qf-243 'hostname'          # 应输出 243 的计算机名
ssh qf-190 'hostname; uptime'  # 经 243 落到 190
scp -o ProxyJump=qf-243 file root@qf-190:/tmp/   # 文件走同一条链路
```

## 9. 验收后交给 243 agent 的下一步

pc117 能 `ssh qf-190` 之后，190 上的部署按
`docs/runbooks/190-handoff-for-243-agent.md` 执行；243 自己不需要跑面板或控制面。

## 10. 回滚

```powershell
Stop-Service sshd; Set-Service -Name sshd -StartupType Disabled
Remove-NetFirewallRule -DisplayName "OpenSSH jump from pc117"
Remove-LocalUser -Name qfops
```

190 侧只需删除 `~/.ssh/authorized_keys` 里注释为 `pc117->190 jump` 的那一行。

## 11. 常见失败

| 现象 | 原因 |
|---|---|
| 243 上密码登录被拒 | `PasswordAuthentication no` 生效，这是预期；用密钥 |
| 243 日志 `Authentication refused: bad ownership` | `authorized_keys` 的 ACL 没收紧（§2 的 `icacls`） |
| 公钥是对的但仍要求密码 | 账号在 Administrators 组 → sshd 读的是 `administrators_authorized_keys` |
| `ssh qf-190` 卡在 banner | 190 的 pre-auth 占满（§7），或到了 190 但 190:22 有转发层 |
| pc117 连 243:22 超时 | 防火墙 `RemoteAddress` 写错，或 pc117 出口 IP 变了 |
| `ProxyJump` 报 `Permission denied (publickey)` | 190 上没装 pc117 的公钥（§6） |
