# K8s-01: chạy server trong Kubernetes (K3s local)

## 1. Ý tưởng

Với `docker run` bạn ra lệnh từng bước ("chạy cái này, giới hạn thế này"). Với Kubernetes bạn **khai báo trạng thái
mong muốn** trong file YAML ("luôn có 1 bản server, mỗi bản 1 CPU và 3 GiB"), và K8s tự làm cho thực tế khớp: bản nào
chết thì dựng lại, cập nhật thì thay dần.

| Khái niệm | Ví dụ quán cà phê | Trong bài |
|---|---|---|
| **Pod** | một quầy pha chế (1 hay vài container ở chung) | một container server |
| **Deployment** | quản lý: "luôn có đúng N quầy chạy" | `replicas`, `template` của Pod |
| **Service** | số điện thoại chung của quán, tự chuyển cuộc gọi tới quầy đang rảnh | tên ổn định `benchmark-server` |
| **Cluster / node** | toà nhà và các tầng | K3s chạy trong Docker, 1 node |

K3s là bản K8s gọn nhẹ. `k3d` chạy K3s **bên trong một container Docker**, nên cả cluster nằm gọn trên máy bạn.

## 2. Giới hạn tài nguyên chính là cgroup bạn đã biết

| `docker run` | `resources.limits` trong YAML | Kết quả trong container |
|---|---|---|
| `--cpus=1` | `cpu: "1"` | `/sys/fs/cgroup/cpu.max` = `100000 100000` (hạn ngạch 100 ms mỗi kỳ 100 ms) |
| `--memory=3g` | `memory: 3Gi` | `/sys/fs/cgroup/memory.max` = `3221225472` |

Nên hiện tượng **CPU throttling** của Tuning 3 xảy ra y hệt trong K8s. `limits.cpu` là **trần**, còn `requests.cpu` là
**phần được đảm bảo** khi xếp Pod vào node. Ở đây đặt `requests` bằng `limits`.

## 3. Cách ta chạy

Cluster và image đã dựng sẵn bằng các lệnh sau (chỉ làm một lần):

```bash
brew install k3d
k3d cluster create benchmark --servers 1 --agents 0 --wait
./scripts/build.sh
docker build -t benchmark-server:dev .
k3d image import benchmark-server:dev -c benchmark
```

Cluster không có registry, nên image phải **nạp tay** vào cluster. Vì vậy trong YAML có
`imagePullPolicy: IfNotPresent` (nếu để mặc định cho tag `:dev` thì K8s vẫn sẽ thử kéo từ mạng).
Sau khi build lại code, phải build image và `k3d image import` lại, rồi `kubectl rollout restart deploy/benchmark-server`.

## 4. Việc của bạn: `k8s/server.yaml`

Điền các chỗ `___` (5 chỗ, mỗi chỗ một bước):

| Bước | Chỗ trống | Gợi ý |
|---|---|---|
| 1 | `replicas` | hiện cần mấy bản? (cả bài đo dùng 1 server) |
| 2 | `containerPort` và `targetPort` | cổng server nghe, xem `args` ở ngay trên |
| 3 | `limits.cpu`, `limits.memory` | khớp bảng ở mục 2 |
| 4 | `path` của `readinessProbe` | server có sẵn một đường dẫn kiểm tra sống, bạn đã dùng nhiều lần |

Kiểm tra:

```bash
./scripts/k8s-check.sh
```

Script áp YAML, chờ Pod sẵn sàng, đọc **giới hạn cgroup thật bên trong Pod**, rồi gọi `/health` và `/work` qua Service.
Lỗi sẽ in một dòng `FAIL: ...` nói rõ sai ở đâu.

## 5. Lệnh hay dùng khi mắc kẹt

```bash
kubectl get pods
kubectl describe pod -l app=benchmark-server   # xem phần Events ở cuối
kubectl logs deploy/benchmark-server
```
