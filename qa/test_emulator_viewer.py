"""Read-only observer security/protocol tests. No remote emulator or credentials needed."""
import base64
import http.client
import json
import threading
import time
import unittest
from unittest.mock import patch

from emulator_viewer import Observer, ViewerServer, ViewerHandler, decode_checks, scrub_tree, COOKIE


class ProtocolTests(unittest.TestCase):
    def check(self, name, data, at='2026-11-25T12:00:00Z'):
        return dict(name=name, completed_at=at, output=dict(text=json.dumps(data)))

    def test_chunk_reassembly_and_run_isolation(self):
        text=json.dumps(dict(action=dict(op='tap',x=1,y=2),hierarchy='<hierarchy/>'))
        image=base64.b64encode(b'\xff\xd8jpeg').decode()
        checks=[self.check('nuvio-qa-result-123-a-00-observation-1',dict(part=1,total=2,data=text[10:])),
                self.check('nuvio-qa-result-123-a-00-image-0',dict(part=0,total=1,data=image)),
                self.check('nuvio-qa-result-123-a-00-observation-0',dict(part=0,total=2,data=text[:10])),
                self.check('nuvio-qa-result-999-a-00-observation-0',dict(part=0,total=1,data='{}'))]
        decoded,_,_=decode_checks(checks,'123')
        self.assertEqual(len(decoded),1)
        self.assertEqual(decoded[0]['record']['action']['op'],'tap')
        self.assertEqual(decoded[0]['image'],b'\xff\xd8jpeg')

    def test_partial_and_malformed_payloads_are_not_published(self):
        checks=[self.check('nuvio-qa-result-123-a-00-observation-0',dict(part=0,total=2,data='{}')),
                self.check('nuvio-qa-result-123-b-00-observation-0',[])]
        self.assertEqual(decode_checks(checks,'123')[0],[])

    def test_expiration_unicode_and_invalid_run(self):
        observer=Observer('123')
        self.assertTrue(observer.valid_token(observer.token))
        self.assertFalse(observer.valid_token('日本語'))
        observer.deadline=time.monotonic()-1
        self.assertFalse(observer.valid_token(observer.token))
        with self.assertRaises(ValueError):Observer('../../123')
        with self.assertRaises(ValueError):Observer('123',121)

    def test_redaction_preserves_json_structure_and_xss_is_only_text(self):
        tree={'logs':'authorization: Bearer secret\nhttps://example.invalid/file?token=private',
              'hierarchy':'<img src=x onerror=alert(1)>','bool':True,'n':3}
        result=scrub_tree(tree)
        self.assertNotIn('secret',result['logs'])
        self.assertNotIn('private',result['logs'])
        self.assertEqual(result['hierarchy'],tree['hierarchy'])
        self.assertEqual(json.loads(json.dumps(result)),result)

    def test_automatic_capture_can_only_inspect(self):
        observer=Observer('123');observer.viewer_seen=time.monotonic()
        with patch('emulator_viewer.subprocess.run') as run:
            run.return_value.returncode=0
            run.return_value.stdout='{"command":"abc"}\n'
            observer.capture_if_idle()
            command=run.call_args.args[0]
            self.assertEqual(json.loads(command[command.index('--actions')+1]),[{'op':'inspect'}])
            observer.capture_if_idle()
            self.assertEqual(run.call_count,1)

    def test_operator_round_prevents_background_capture_interference(self):
        observer=Observer('123');observer.viewer_seen=time.monotonic();observer.commands['operator']={'actions':[{'op':'tap'}]}
        with patch('emulator_viewer.subprocess.run') as run:
            observer.capture_if_idle();run.assert_not_called()


class HTTPTests(unittest.TestCase):
    def setUp(self):
        self.observer=Observer('123',auto_capture=False)
        self.server=ViewerServer(('127.0.0.1',0),ViewerHandler)
        self.server.observer=self.observer;self.server.allowed_hosts={'127.0.0.1'}
        self.thread=threading.Thread(target=self.server.serve_forever,daemon=True);self.thread.start()

    def tearDown(self):
        self.server.shutdown();self.server.server_close();self.thread.join()

    def request(self,method,path,body=None,authenticated=False,headers=None):
        conn=http.client.HTTPConnection('127.0.0.1',self.server.server_port,timeout=3)
        combined=headers or {}
        if authenticated:combined['Cookie']=f'{COOKIE}={self.observer.token}'
        conn.request(method,path,body,combined);response=conn.getresponse()
        status=response.status;head=dict(response.getheaders());content=response.read();conn.close()
        return status,head,content

    def test_private_data_requires_authentication(self):
        for path in ('/api/state','/api/screen','/unknown'):
            self.assertEqual(self.request('GET',path)[0],401)
        self.assertEqual(self.request('GET','/')[0],200)

    def test_login_cookie_and_security_headers(self):
        status,headers,_=self.request('POST','/api/session',json.dumps({'token':self.observer.token}))
        self.assertEqual(status,200)
        for flag in ('HttpOnly','Secure','SameSite=Strict','Max-Age='):
            self.assertIn(flag,headers['Set-Cookie'])
        self.assertEqual(headers['Cache-Control'],'no-store, max-age=0')
        self.assertEqual(headers['Referrer-Policy'],'no-referrer')
        self.assertIn("default-src 'none'",headers['Content-Security-Policy'])

    def test_authenticated_view_is_read_only(self):
        status,_,body=self.request('GET','/api/state',authenticated=True)
        self.assertEqual(status,200);self.assertTrue(json.loads(body)['readOnly'])
        self.assertEqual(self.request('POST','/api/control','{}',True)[0],405)
        self.assertEqual(self.request('GET','/api/control?op=tap',authenticated=True)[0],404)

    def test_host_origin_bad_token_and_expired_access_are_rejected(self):
        self.assertEqual(self.request('GET','/',headers={'Host':'evil.invalid'})[0],403)
        self.assertEqual(self.request('POST','/api/session','{}',headers={'Origin':'https://evil.invalid'})[0],403)
        self.assertEqual(self.request('POST','/api/session','{"token":"wrong"}')[0],401)
        self.observer.deadline=time.monotonic()-1
        self.assertEqual(self.request('GET','/api/state',authenticated=True)[0],401)

    def test_static_routes_are_allowlisted_and_no_credential_is_embedded(self):
        status,_,body=self.request('GET','/')
        self.assertNotIn(self.observer.token.encode(),body)
        self.assertEqual(self.request('GET','/../../.git/config',authenticated=True)[0],404)
        self.assertEqual(self.request('GET','/viewer.js')[0],200)
        self.assertEqual(self.request('GET','/viewer.css')[0],200)


if __name__=='__main__':unittest.main()
