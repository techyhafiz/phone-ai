"""Prepare temporary test inputs only. No Gemini calls, credentials or recorded user data."""
from pathlib import Path
import io, math, random, struct, subprocess, sys, tempfile, wave, urllib.request, shutil
import numpy as np
import pyarrow.parquet as pq

DEST=Path(sys.argv[1])
# Separate from the original 50 scenarios. Five acoustic profiles per name.
names="""सई माधवी माधव प्रियंका शरद गीता किरण मृणाल अनघा शिवानी
विजया मंदार भास्कर उषा राजीव सुरेश राधा गणेश संतोष गौरी
विनायक नंदा प्रकाश ज्योती सुजाता प्रदीप विशाल हर्षदा संजय रवि
अनिल सुनील अनिता जयंत विकास मोहन अभय सुचित्रा वैभव माधुरी
शिवाजी अक्षय अंजली अर्चना वर्षा नीरज वसंत निरंजन मनोज पल्लवी
शुभदा ऋतुजा अजय सुषमा सुमित धीरज शंकर शीतल अमोल दिव्या
वंदना हेमंत रेखा वैदेही निलेश प्रज्वल भारती महेश सुधीर शिल्पा
योगेश मिलिंद चंद्रकांत मेघा रमेश मंगला नितीन स्वप्निल सुहास नील
अशोक राणी वैजयंती रवींद्र विनोद राजेश लता सागर नम्रता कांचन
स्नेहा प्रतीक विद्या सचिन दिलीप महेंद्र कल्पना कुमार दीपक प्रिया""".split()
assert len(set(names))==len(names)==100
def blob(f,data):
    f.write(struct.pack('>I',len(data)))
    f.write(data)
def images(f):
    # IIIT test split only. Each runner discards all images after instrumentation.
    source='https://huggingface.co/datasets/c3rl/IIIT-INDIC-HW-WORDS-Hindi/resolve/2a27244ff5f5f5eaaf86aa4b9411beb356921f51/data/test-00000-of-00001.parquet'
    with tempfile.TemporaryDirectory() as tmp:
        path=Path(tmp)/'test.parquet'
        subprocess.run(['curl','--silent','--show-error','--fail','--location','--max-time','180','--retry','2','-o',str(path),source],check=True)
        assert path.stat().st_size==254946812
        src=pq.ParquetFile(path)
        # Evenly distributed sample without prediction-based filtering.
        indices=set(random.Random(307).sample(range(src.metadata.num_rows),500))
        offset=count=0
        for batch in src.iter_batches(batch_size=256):
            for n,row in enumerate(batch.to_pylist(),offset):
                if n not in indices: continue
                blob(f,row['text'].encode('utf-8'))
                blob(f,row['image']['bytes'])
                count+=1
            offset+=batch.num_rows
        assert count==500
def voices(f):
    engines=subprocess.check_output(['espeak-ng','--voices'],text=True)
    voice='mr' if any(len(s.split())>1 and s.split()[1]=='mr' for s in engines.splitlines()) else 'hi'
    print('Synthetic voice language',voice)
    rng=np.random.default_rng(206)
    for j,name in enumerate(names):
        for profile in range(5):
            wav=subprocess.check_output(['espeak-ng','-v',voice,'-s',str(145+profile*10),'--stdout',name])
            with wave.open(io.BytesIO(wav)) as w:
                samples=np.frombuffer(w.readframes(180000),dtype='<i2').astype(float)
                x=np.interp(np.arange(0,len(samples),w.getframerate()/16000),np.arange(len(samples)),samples)
            x=x*13000/max(1,np.max(np.abs(x)))
            x=np.pad(x,(4800,20000))
            x[800:]+=0.18*x[:-800].copy()
            x=x*(1-profile*.14)+rng.normal(0,profile*58,len(x))
            blob(f,name.encode('utf-8'))
            blob(f,np.clip(x,-32768,32767).astype('<i2').tobytes())
with DEST.open('wb') as f:
    images(f)
    voices(f)
print('Prepared 500 handwriting images and 500 name clips')
