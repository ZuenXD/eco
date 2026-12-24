import http.server, ssl, json, threading, socket, os
D=os.path.dirname(os.path.abspath(__file__))
def f(n): return open(os.path.join(D,n),'rb').read()
def page(id,user,**kw):
    item={"id":id,"desc":"esta parte uff #edit #fyp","author":{"uniqueId":user},"music":{"title":"original sound","authorName":user,"original":True,"playUrl":"https://sf16.tiktokcdn.com/song.mp3"},
      "video":{"duration":12,"cover":"https://p16.tiktokcdn.com/c1.jpg","playAddr":"https://v16-webapp-prime.tiktok.com/v.mp4"}}
    item["video"].update(kw)
    return data({"webapp.video-detail":{"statusCode":0,"itemInfo":{"itemStruct":item}}})
def data(scope): return ('<html><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">%s</script></html>'%json.dumps({"__DEFAULT_SCOPE__":scope})).encode()
LOG=open(os.path.join(D,'log.txt'),'w',buffering=1)
class H(http.server.BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(self,*a): pass
    def out(self,code,body=b'',ct='text/html',**h):
        self.send_response(code); self.send_header('Content-Type',ct); self.send_header('Content-Length',str(len(body)))
        for k,v in h.items(): self.send_header(k.replace('_','-'),v)
        self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        host=self.headers.get('Host',''); p=self.path.split('?')[0]; ck=self.headers.get('Cookie','')
        LOG.write(f"{host}{self.path} cookie={ck!r}\n")
        W='https://www.tiktok.com'
        if p=='/ZMok/': return self.out(301,Location=W+'/@velvet.edits/video/77')
        if p=='/ZMbad/': return self.out(302,Location='https://example.com/steal')
        if p=='/@velvet.edits/video/77': return self.out(200,page('77','velvet.edits'),Set_Cookie='tt_chain_token=abc; Domain=.tiktok.com; Path=/; Secure')
        if p=='/@wait/video/88':
            if 'human=1' in ck: return self.out(200,page('88','wait'),Set_Cookie='tt_chain_token=abc; Domain=.tiktok.com; Path=/; Secure')
            return self.out(200,b"<html>Please wait...<img src='https://example.com/track.gif'><script>document.cookie='human=1; domain=.tiktok.com; path=/; secure';setTimeout(function(){location.reload()},300)</script></html>")
        if p=='/@gone/video/99': return self.out(200,data({"webapp.video-detail":{"statusCode":10204}}))
        if p=='/ZMsong/': return self.out(301,Location=W+'/@tune/video/33')
        if p=='/@tune/video/33': return self.out(200,page('33','tune',playAddr='https://v16-webapp-prime.tiktok.com/tune.mp4'))
        if p=='/ZMphoto/': return self.out(301,Location=W+'/@pics/photo/55?_r=1&_t=x')
        if p=='/@pics/photo/55': return self.out(200,data({"seo.abtest":{"canonical":W+"/@pics/photo/55"}}))
        if p=='/@pics/video/55': return self.out(200,page('55','pics',playAddr='',duration=0))
        if p=='/@waitpics/photo/44' and 'human=1' in ck: return self.out(200,data({"seo.abtest":{}}))
        if p=='/@waitpics/video/44' and 'human=1' in ck: return self.out(200,page('44','waitpics',playAddr=''))
        if p in('/@waitpics/photo/44','/@waitpics/video/44'):
            return self.out(200,b"<html>Please wait...<script>document.cookie='human=1; domain=.tiktok.com; path=/; secure';setTimeout(function(){location.reload()},300)</script></html>")
        if p=='/@mute/video/66': return self.out(200,page('66','mute',playAddr='https://v16-webapp-prime.tiktok.com/silent.mp4'))
        if p=='/v.mp4':
            if 'tt_chain_token=abc' not in ck or 'tiktok.com' not in self.headers.get('Referer',''): return self.out(403)
            return self.out(200,f('v.mp4'),'video/mp4')
        if p in('/tune.mp4','/silent.mp4','/song.mp3','/c1.jpg'): return self.out(200,f(p[1:]),'application/octet-stream')
        if p=='/api/search': return self.out(200,json.dumps([{"trackName":"Die For You","artistName":"Ana","albumName":"x","plainLyrics":"Primera línea\nSegunda línea"}]).encode(),'application/json')
        self.out(404)
def dns():
    s=socket.socket(socket.AF_INET,socket.SOCK_DGRAM); s.bind(('127.0.0.1',53))
    while True:
        q,a=s.recvfrom(512); i=12
        while q[i]: i+=q[i]+1
        end=i+5; t=q[i+1:i+3]
        ok=t==b'\0\1'
        s.sendto(q[:2]+b'\x81\x80'+q[4:6]+(b'\0\1' if ok else b'\0\0')+b'\0\0\0\0'+q[12:end]+(b'\xc0\x0c\0\1\0\1\0\0\0\x3c\0\4'+bytes([10,0,2,2]) if ok else b''),a)
threading.Thread(target=dns,daemon=True).start()
srv=http.server.ThreadingHTTPServer(('127.0.0.1',443),H)
c=ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER); c.load_cert_chain(os.path.join(D,'srv.pem'),os.path.join(D,'srv.key')); srv.socket=c.wrap_socket(srv.socket,server_side=True)
srv.serve_forever()
