# k3s trên `unbutu` (K8S-1, ADR-0010)

Bản sao cấu hình đang chạy trên server – admin cài tay, CI không đụng tới.

| File trong repo | Trên server |
|---|---|
| `config.yaml` | `/etc/rancher/k3s/config.yaml` |
| `10-wait-tailscale.conf` | `/etc/systemd/system/k3s.service.d/10-wait-tailscale.conf` |

Cài (đã làm 2026-11-29, k3s `v1.37.2+k3s1`, kênh `stable`):
```bash
sudo ufw allow from 10.42.0.0/16 comment "k3s pods"
sudo ufw allow from 10.43.0.0/16 comment "k3s services"
# chép 2 file trên vào đúng chỗ, rồi:
curl -sfL https://get.k3s.io -o /tmp/k3s-install.sh && sudo INSTALL_K3S_CHANNEL=stable sh /tmp/k3s-install.sh
```

Kubeconfig trên Mac (qua tailnet, không in ra màn hình):
```bash
ssh unbutu 'sudo cat /etc/rancher/k3s/k3s.yaml' \
  | sed -e 's#https://127.0.0.1:6443#https://100.67.135.86:6443#' -e 's/: default$/: unbutu/' > ~/.kube/unbutu.yaml
chmod 600 ~/.kube/unbutu.yaml && export KUBECONFIG=~/.kube/unbutu.yaml && kubectl get nodes
```

Cổng: API `100.67.135.86:6443` (+ `[::1]:6443`), kubelet `100.67.135.86:10250`, còn lại `127.0.0.1`. Không cổng nào trên `0.0.0.0`
(đã tắt Traefik, servicelb; flannel `host-gw` nên không có VXLAN `udp 8472`). Đổi config → `sudo systemctl restart k3s`.
Gỡ hẳn: `sudo /usr/local/bin/k3s-uninstall.sh` (chỉ đụng containerd của k3s, không đụng Docker).

**Bẫy:** đổi `flannel-backend` sau khi đã cài → bridge `cni0` giữ MTU cũ (VXLAN 1450) trong khi pod mới 1500 → gói lớn rơi
(TCP bắt tay được nhưng tải dữ liệu treo, vd. Argo CD `git fetch` `DeadlineExceeded`). Sửa: `sudo ip link set cni0 mtu 1500`
rồi `kubectl rollout restart` các pod tạo trước đó.
