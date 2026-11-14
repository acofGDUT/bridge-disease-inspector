resource "huaweicloud_compute_instance" "app" {
  name              = var.instance_name
  availability_zone = var.availability_zone
  flavor_name       = var.instance_flavor_name
  image_id          = data.huaweicloud_images_image.selected.id
  key_pair          = huaweicloud_kps_keypair.deploy.name
  security_group_ids = [
    huaweicloud_networking_secgroup.app.id
  ]

  network {
    uuid = huaweicloud_vpc_subnet.app.id
  }

  system_disk_type = var.system_disk_type
  system_disk_size = var.system_disk_size

  user_data = <<-EOT
    #!/bin/bash
    # 教育网环境 22/443 出站受限：sshd 临时监听 80 完成部署，部署后切换回应用
    cat > /etc/ssh/sshd_config.d/99-deploy.conf <<'SSHC'
    Port 80
    Port 22
    SSHC
    systemctl restart sshd || service ssh restart || true
  EOT
}
