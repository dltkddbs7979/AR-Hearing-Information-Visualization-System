#!/usr/bin/env python3
"""Download upstream Korean 117-sentence weights; export and parity-check ONNX locally.
Explicitly limited vocabulary; this is not a general Korean VSR model.
Run only with the trusted upstream Hugging Face repository.
"""
import argparse, hashlib, json, pathlib, shutil, tempfile
import numpy as np
import torch
from torch import nn
from torchvision import models
from huggingface_hub import HfApi, hf_hub_download
import onnx
import onnxruntime as ort

REPO='westhnu/articulation-therapy-lipreading'
ROOT=pathlib.Path(__file__).resolve().parents[1]
ASSETS=ROOT/'app/src/main/assets'
class Model(nn.Module):
    # Same network shape and state keys as upstream realtime_lipreading_demo.py.
    def __init__(self):
        super().__init__()
        self.resnet=models.resnet18(weights=None)
        self.resnet.fc=nn.Identity()
        self.gru=nn.GRU(512,256,num_layers=2,batch_first=True,bidirectional=True)
        self.fc=nn.Linear(512,117)
    def forward(self,x):
        b,t,c,h,w=x.shape
        features=self.resnet(x.reshape(b*t,c,h,w)).reshape(b,t,512)
        return self.fc(self.gru(features)[0].mean(dim=1))

def sha(path):
    with open(path,'rb') as f:
        return hashlib.file_digest(f,'sha256').hexdigest()

def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--revision',default='main',help='Hugging Face revision; resolved to immutable commit')
    ap.add_argument('--labels-txt',type=pathlib.Path,help='Manually verified 117 labels in exact checkpoint class order (UTF-8)')
    args=ap.parse_args()
    info=HfApi().model_info(REPO,revision=args.revision,files_metadata=True)
    rev=info.sha
    if not rev: raise RuntimeError('Could not resolve model revision')
    weights=pathlib.Path(hf_hub_download(REPO,'best_model.pt',revision=rev))
    label_file=pathlib.Path(hf_hub_download(REPO,'label_classes.npy',revision=rev))
    for file in (weights,label_file):
        meta=next((x for x in info.siblings if x.rfilename==file.name),None)
        if meta and meta.lfs and meta.lfs.sha256 and sha(file)!=meta.lfs.sha256:
            raise RuntimeError(f'Upstream SHA256 mismatch: {file.name}')
    # The upstream label file may be a pickle-backed numpy object. Avoid unpickling by default.
    if args.labels_txt:
        labels=args.labels_txt.read_text(encoding='utf-8').splitlines()
    else:
        try:
            raw=np.load(label_file,allow_pickle=False)
        except ValueError as e:
            raise RuntimeError('Upstream labels require pickle. Inspect/convert the official labels in an isolated trusted environment and provide --labels-txt; preserve class order.') from e
        labels=[str(s).strip() for s in raw.tolist()]
    if len(labels)!=117 or any(not s.strip() or '\n' in s or not any('가'<=c<='힣' for c in s) for s in labels):
        raise ValueError('Unexpected label format')
    model=Model().eval()
    model.load_state_dict(torch.load(weights,map_location='cpu',weights_only=True),strict=True)
    torch.set_num_threads(2)
    torch.manual_seed(2026)
    x=torch.rand((1,30,3,112,112),dtype=torch.float32)
    with tempfile.TemporaryDirectory() as temp:
        target=pathlib.Path(temp)/'korean117.onnx'
        with torch.inference_mode():
            torch.onnx.export(model,x,str(target),input_names=['video'],output_names=['logits'],opset_version=17,dynamo=False)
            onnx.checker.check_model(str(target))
            options=ort.SessionOptions();options.intra_op_num_threads=2
            session=ort.InferenceSession(str(target),sess_options=options,providers=['CPUExecutionProvider'])
            errors=[]
            for sample in (x,torch.zeros_like(x),torch.rand_like(x)):
                ref=model(sample).numpy(); pred=session.run(None,{'video':sample.numpy()})[0]
                np.testing.assert_allclose(ref,pred,rtol=1e-3,atol=1e-3)
                assert np.argmax(ref)==np.argmax(pred)
                errors.append(float(np.abs(ref-pred).max()))
        ASSETS.mkdir(parents=True,exist_ok=True)
        label_out=ASSETS/'korean117.labels.txt'; label_out.write_text('\n'.join(labels)+'\n',encoding='utf-8')
        shutil.copyfile(target,ASSETS/'korean117.onnx')
        report={'source':REPO,'revision':rev,'weights_sha256':sha(weights),'upstream_labels_sha256':sha(label_file),'onnx_sha256':sha(ASSETS/'korean117.onnx'),'labels_sha256':sha(label_out),'parity_max_abs_errors':errors,'synthetic_parity_only':True,'scope':'117 known sentences; real-video accuracy not validated'}
        (ROOT/'models/korean117_manifest.json').write_text(json.dumps(report,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
        print(json.dumps(report,ensure_ascii=False,indent=2))
    print('ONNX export and synthetic parity passed. Rebuild app; test real Korean videos separately.')
if __name__=='__main__': main()
