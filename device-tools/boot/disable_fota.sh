#!/system/bin/sh
sleep 15
pm disable com.zte.zdm
pm hide com.zte.zdm
pm uninstall -k --user 0 com.zte.zdm
pm uninstall -k --user 0 cn.zte.aftersale
pm uninstall -k --user 0 com.zte.zdmdaemon
pm uninstall -k --user 0 com.zte.zdmdaemon.install
pm uninstall -k --user 0 com.zte.analytics
pm uninstall -k --user 0 com.zte.neopush
am force-stop com.zte.zdm
umount /system/priv-app/dm_mfv/dm_mfv.apk
touch /data/d.apk
mount --bind /data/d.apk /system/priv-app/dm_mfv/dm_mfv.apk
am force-stop com.zte.zdm
sync
exit 0
