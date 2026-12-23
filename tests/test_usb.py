"""Exercise USB flow choices without touching the computer's real USB devices."""
import hashlib
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch, Mock

from tools import usb_phone as usb


class TestUSB(unittest.TestCase):
    def test_offline_no_service_no_reverse_preserves_installed_data(self):
        with patch.object(usb, 'local_adb'),patch.object(usb,'usb_target') as target, \
                patch.object(usb,'get_ready') as ready,patch.object(usb,'map_usb') as reverse, \
                patch.object(usb,'verified_payload',return_value=('checked.apk','a'*64)), \
                patch.object(usb.secrets,'token_hex',return_value='b'*24), \
                patch('builtins.print'),patch('builtins.input',side_effect=['','1','1']):
            phone=target.return_value
            usb.offline_install()
            target.assert_not_called()
            path='/data/local/tmp/wenan-'+'b'*24+'.apk'
            install=['','a'*64+'  '+path,'Success','','package:base.apk']
            self.assertIn(usb.VERSION, ('2.0.0', '2.1.0', '2.1.1', '2.1.2'))
            self.assertEqual(usb.APK.name, usb.apk_name(usb.VERSION))
            phone.side_effect=install+[f'    versionName={usb.VERSION}\n']+install+['    versionName=1.0.0\n']
            usb.offline_install()
            self.assertEqual([v.args for v in phone.call_args_list],[
                ('push','-Z','checked.apk',path),('shell','sha256sum',path),
                ('shell','pm','install','-r',path),('shell','unlink',path),('shell','pm','path',usb.PACKAGE),
                ('shell','dumpsys','package',usb.PACKAGE)])
            with self.assertRaises(usb.ConnectionIssue):usb.offline_install()
            ready.assert_not_called()
            reverse.assert_not_called()

    def test_installer_refuses_damaged_copy(self):
        phone=Mock(side_effect=['','a'*64,''])
        with patch.object(usb,'verified_payload',return_value=('文件名有中文.apk','b'*64)), \
             patch('builtins.print'),self.assertRaises(usb.ConnectionIssue):
            usb.install(phone)
        sent,checked,removed=[c.args for c in phone.call_args_list]
        self.assertRegex(sent[-1],r'^/data/local/tmp/wenan-[a-f0-9]{24}\.apk$')
        self.assertEqual(checked,('shell','sha256sum',sent[-1]))
        self.assertEqual(removed,('shell','unlink',sent[-1]))

    def test_v2_versioned_receipt(self):
        with TemporaryDirectory() as tmp:
            for version in ('2.0.0', '2.1.0', '2.1.1', '2.1.2'):
                apk = Path(tmp)/usb.apk_name(version)
                apk.write_bytes(('offline-'+version).encode('ascii'))
                digest = hashlib.sha256(apk.read_bytes()).hexdigest()
                receipt = apk.with_name(f'android-verification-{version}.txt')
                receipt.write_text(f"{apk.name}\nSHA-256 {digest}\npackage: name='{usb.PACKAGE}'\n",'utf8')
                self.assertEqual(usb.verified_apk(apk), str(apk))
            # Multiple versions may coexist. A renamed receipt for the previous package must fail.
            receipt.write_bytes(apk.with_name('android-verification-2.0.0.txt').read_bytes())
            with self.assertRaises(usb.ConnectionIssue):
                usb.verified_apk(apk)

    def test_usb_only_selects_one_fixed_transport(self):
        calls = []
        def adb(exe, *args):
            calls.append(args)
            return {('-d','get-state'):'device',('-d','get-serialno'):'My-Device',
                ('devices','-l'):'List of devices attached\nemulator-5584  device transport_id:45\nMy-Device device product:Custom transport_id:71\n',
                ('-t','71','get-serialno'):'My-Device',('-t','71','reverse','--list'):''}[args]
        with patch.object(usb,'execute',adb):
            self.assertFalse(usb.reverse_target(usb.usb_target('adb'),'tcp:18742'))
        self.assertEqual(calls[-1],('-t','71','reverse','--list'))

    def test_decline_install_or_exit(self):
        with patch.object(usb,'local_adb'), patch.object(usb,'usb_target') as target, \
             patch.object(usb,'install') as install, patch.object(usb,'get_ready') as ready, \
             patch('builtins.print'), patch('builtins.input',side_effect=['0','2','']):
            usb.main()
            target.assert_not_called()
            usb.main()
            install.assert_not_called()
            ready.assert_not_called()

    def test_refuse_emulator_wireless_changes_or_ambiguous_transport(self):
        for answers in [
            ['unauthorized'],['device','emulator-5584'],['device','192.168.0.11:1111'],
            ['device','device-a','device-a device transport_id:1\ndevice-a device transport_id:2'],
            ['device','device-a','device-a device transport_id:3','device-b']]:
            with self.subTest(answers=answers),patch.object(usb,'execute',side_effect=answers):
                with self.assertRaises(usb.ConnectionIssue):
                    usb.usb_target('adb')

    def test_reverse_without_overwrite_or_disconnect_all(self):
        phone=Mock(side_effect=['','', 'UsbFfs tcp:18742 tcp:18742', 'UsbFfs tcp:18742 tcp:18742',
                     'UsbFfs tcp:18742 tcp:18742','','UsbFfs tcp:111 tcp:222','UsbFfs tcp:111 tcp:222'])
        self.assertTrue(usb.map_usb(phone,18742,True))
        self.assertFalse(usb.map_usb(phone,18742,True))
        self.assertTrue(usb.map_usb(phone,18742,False))
        self.assertFalse(usb.map_usb(phone,18742,False))
        self.assertEqual([a.args for a in phone.call_args_list if '--list' not in a.args], [
            ('reverse','--no-rebind','tcp:18742','tcp:18742'),('reverse','--remove','tcp:18742')])

    def test_foreign_port_preserved(self):
        for connect in (False,True):
            phone=Mock(return_value='UsbFfs tcp:18742 tcp:9100\n')
            with self.assertRaises(usb.ConnectionIssue):
                usb.map_usb(phone,18742,connect)
            phone.assert_called_once_with('reverse','--list')

    def test_refuse_changed_apk(self):
        with TemporaryDirectory() as tmp:
            apk=Path(tmp)/'app.apk'
            apk.write_bytes(b'example')
            digest=hashlib.sha256(apk.read_bytes()).hexdigest()
            apk.with_name('android-verification.txt').write_text(f"app.apk\nSHA-256 {digest}\npackage: name='{usb.PACKAGE}'\n",'utf8')
            self.assertEqual(usb.verified_apk(apk),str(apk))
            apk.write_bytes(b'changed')
            with self.assertRaises(usb.ConnectionIssue):
                usb.verified_apk(apk)

    def test_disconnect_skips_backend_and_install(self):
        with patch.object(usb,'local_adb'), patch.object(usb,'usb_target') as target, \
             patch.object(usb,'install') as install, patch.object(usb,'get_ready') as ready, \
             patch('builtins.print'), patch('builtins.input',return_value='3'):
            target.return_value.return_value=''
            usb.main()
            target.return_value.assert_called_once_with('reverse','--list')
            install.assert_not_called()
            ready.assert_not_called()
