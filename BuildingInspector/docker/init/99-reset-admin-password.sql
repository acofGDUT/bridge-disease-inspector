-- 首次初始化时把管理员密码改成与默认环境变量一致的占位口令 changeme。
-- 若依加密方式：md5(login_name + password + salt)
UPDATE sys_user
SET password = MD5(CONCAT(login_name, 'changeme', salt))
WHERE login_name = 'admin';
