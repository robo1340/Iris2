"""Runs the ORIGINAL Iris 1.1.2 modem code (unmodified) on files made by ChannelFile.

usage: old_iris.py <Iris-main dir> make <out.pcm> <payload bytes>
       old_iris.py <Iris-main dir> decode <rx file> <payload bytes>
Only Android/kivy imports are stubbed.
"""
import sys, os, types, io, tempfile, logging
import numpy as np

src = os.path.abspath(sys.argv[1])
args = [os.path.abspath(a) if i == 1 else a for i, a in enumerate(sys.argv[2:])]
class Quiet:
	def __getattr__(self, n):
		return lambda *a, **k: None
for name in ('kivy', 'kivy.utils', 'kivy.logger', 'func_timeout'):
	sys.modules[name] = types.ModuleType(name)
sys.modules['kivy'].utils = sys.modules['kivy.utils']
sys.modules['kivy.logger'].Logger = Quiet()
sys.modules['func_timeout'].func_set_timeout = lambda t: (lambda f: f)
os.chdir(tempfile.mkdtemp())  # config.py writes files into the working directory
sys.path.insert(0, src)
import common, config, send, recv, detect, exceptions, IL2P
common.dumps = lambda s: (s.real * common.scaling).astype('int16').tobytes()  # tostring() is gone from numpy
cfg = config.Configuration(Fs=8000.0, Npoints=2, frequencies=[2000])
eng = IL2P.IL2P_Frame_Engine()
n = int(args[2])
payload = np.frombuffer(bytes((i * 37 + 11) % 95 + 32 for i in range(n)), dtype=np.uint8)

if args[0] == 'make':
	h = IL2P.IL2P_Frame_Header(src_callsign='BAYWAX', payload_size=n)
	frame = eng.encode_frame(h, payload)
	out = io.BytesIO()
	s = send.Sender(out, cfg, carrier_length=750)
	s.write(np.zeros(800)); s.start(); s.modulate(frame.tobytes()); s.write(np.zeros(800))
	open(args[1], 'wb').write(out.getvalue())
	print('old frame: %d bytes on air, %.2f s including the 750 ms carrier' % (len(frame), len(out.getvalue()) / 16000))
	sys.exit()

class Pipe:
	"""Same logic as transceiver.ReceiverPipe.addByte"""
	def reset(self):
		self.b = []; self.need = -1
	def addByte(self, b):
		self.b.append(b)
		if len(self.b) == 64:
			try:
				hd = eng.decode_header(np.array(self.b, dtype=np.uint8), verbose=False)
				self.need = 64 + hd.getRawPayloadSize()
			except Exception:
				return (-1, -1)
		if self.need > 0 and len(self.b) >= self.need:
			return (len(self.b), 0)
		return (len(self.b), 1)

data = open(args[1], 'rb').read()
pos = tot = ok = det = hdr = 0
while pos < len(data):
	c = int.from_bytes(data[pos:pos+4], 'little'); pos += 4
	x = np.frombuffer(data, dtype='<i2', count=c, offset=pos) / common.scaling; pos += 2 * c
	tot += 1
	sig = iter(x)
	good = d = hh = False
	while not good:
		pipe = Pipe(); pipe.reset()
		left = sig.__length_hint__()
		if left < 2000: break
		try:
			g = detect.Detector(config=cfg).run(sig, None)
			if g < 0: continue
			d = True
			recv.Receiver(config=cfg).run(sig, gain=g, output=pipe)
		except exceptions.EndOfFrameDetected:
			hh = True
			try:
				_, s, p = eng.decode_frame(np.array(pipe.b, dtype=np.uint8))
				good = bool(s) and np.array_equal(p, payload)
			except Exception:
				pass
		except Exception:
			pass
	ok += good; det += d; hdr += hh
print('%d %d %d %d' % (tot, det, hdr, ok))
