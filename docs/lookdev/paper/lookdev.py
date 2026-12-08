import numpy as np, json, struct, io, math, zipfile
from PIL import Image,ImageDraw,ImageFont
from pathlib import Path
W,H=600,800
raw=(Path(__file__).resolve().parent/'phone-high.glb').read_bytes(); ln=struct.unpack_from('<I',raw,12)[0]; doc=json.loads(raw[20:20+ln]); blob=raw[28+ln:]
def acc(i):
 a=doc['accessors'][i]; v=doc['bufferViews'][a['bufferView']]; c={'VEC3':3,'VEC2':2,'SCALAR':1}[a['type']]; dt={5126:'<f4',5123:'<u2'}[a['componentType']];return np.frombuffer(blob,dtype=dt,count=a['count']*c,offset=v.get('byteOffset',0)+a.get('byteOffset',0)).reshape(-1,c)
source=np.array(Image.open(Path(__file__).resolve().parent/'shared-screen.png').convert('RGB'))/255.

def norm(a): return a/np.maximum(np.linalg.norm(a,axis=-1,keepdims=True),1e-9)
def srgb(a): return np.where(a<=.0031308,a*12.92,1.055*np.maximum(a,0)**(1/2.4)-.055)
def linear(a): return np.where(a<=.04045,a/12.92,((a+.055)/1.055)**2.4)
def rot(y,p,r):
 y,p,r=np.radians([y,p,r]); cy,sy=np.cos(y),np.sin(y); cp,sp=np.cos(p),np.sin(p); cr,sr=np.cos(r),np.sin(r)
 return np.array([[cy,0,sy],[0,1,0],[-sy,0,cy]]) @ np.array([[1,0,0],[0,cp,-sp],[0,sp,cp]]) @ np.array([[cr,-sr,0],[sr,cr,0],[0,0,1]])

# Actual glTF vertices, normals and UVs; no manually painted device silhouettes.
meshes=[]
for m in doc['meshes']:
 for p in m['primitives']:
  if doc['materials'][p['material']]['name']=='screen-glare':continue
  at=p['attributes']; meshes.append((acc(at['POSITION']),acc(at['NORMAL']),acc(at['TEXCOORD_0']) if 'TEXCOORD_0' in at else None,acc(p['indices']).reshape(-1,3),p['material']))
allp=np.concatenate([m[0] for m in meshes])
def raster(yaw,pitch,roll,fill,offset=(0.,0.)):
 R=rot(yaw,pitch,roll); target=np.zeros(3); f=H/(2*math.tan(math.radians(28)/2)); d=.4
 for _ in range(16):
  vv=allp@R; pp=vv[:,:2]/(d-vv[:,2,None])*f; span=np.ptp(pp,axis=0); ratio=max(span[0]/(W*fill),span[1]/(H*fill));d*=ratio**.85
 eye=R@np.array([0,0,d]); vv=allp@R; pp=vv[:,:2]/(d-vv[:,2,None])*f; center=(pp.max(0)+pp.min(0))/2
 origin=np.array([W/2+offset[0]*W-center[0],H/2+offset[1]*H+center[1]])
 zz=np.full((H,W),np.inf); mat=np.full((H,W),-1,dtype=np.int16); nn=np.zeros((H,W,3)); pos=nn.copy(); uv=np.zeros((H,W,2));
 for p,n,t,tri,mi in meshes:
  pv=(p-eye)@R; depth=-pv[:,2]; xy=pv[:,:2]/depth[:,None]*f*np.array([1,-1])+origin
  for ids in tri:
   q=xy[ids]; xmin=max(0,int(np.floor(q[:,0].min()))); xmax=min(W-1,int(np.ceil(q[:,0].max()))); ymin=max(0,int(np.floor(q[:,1].min()))); ymax=min(H-1,int(np.ceil(q[:,1].max())))
   if xmin>xmax or ymin>ymax:continue
   a,b,c=q; e=b-a; g=c-a; den=e[0]*g[1]-e[1]*g[0]
   if abs(den)<1e-9:continue
   yy,xx=np.mgrid[ymin:ymax+1,xmin:xmax+1]; xx=xx+.5-a[0];yy=yy+.5-a[1]
   u=(xx*g[1]-yy*g[0])/den; v=(e[0]*yy-e[1]*xx)/den; w=1-u-v
   mask=(w>=-1e-6)&(u>=-1e-6)&(v>=-1e-6)
   if not mask.any():continue
   weights=np.stack([w,u,v],axis=-1)/depth[ids]; z=1/weights.sum(-1); sy=slice(ymin,ymax+1);sx=slice(xmin,xmax+1);mask&=(z<zz[sy,sx]);
   if not mask.any():continue
   weight=weights[mask]*z[mask,None];zz[sy,sx][mask]=z[mask]; mat[sy,sx][mask]=mi; nn[sy,sx][mask]=weight@n[ids];pos[sy,sx][mask]=weight@p[ids]
   if t is not None:uv[sy,sx][mask]=weight@t[ids]
 return mat,norm(nn),pos,uv,eye,d

def panel(c,half,peak,color):
 c=np.asarray(c,dtype=float);n=norm(c); right=norm(np.cross(np.array([0,1.,0]),n));up=np.cross(n,right);return c,n,right,up,half,peak,np.array(color)

def shade(mat,nn,pos,uv,eye,style):
 yy,xx=np.mgrid[0:H,0:W]; x=xx/W;y=yy/H
 # Smooth deliberately directional, rather than identical centered radial, background.
 bg0,bg1,finish,lights=style
 f=np.clip(.15+.7*x+.35*(1-y),0,1)[...,None]; bg=np.array(bg0)*(1-f)+np.array(bg1)*f
 mask=mat>=0; px=pos[mask]; N=nn[mask]; V=norm(eye-px); ndv=np.maximum((N*V).sum(-1),.001); refl=2*ndv[:,None]*N-V; idx=mat[mask]; base=np.empty((len(px),3)); metal=np.zeros(len(px)); rough=metal.copy()
 for i,m in enumerate(doc['materials']):
  sel=idx==i; p=m['pbrMetallicRoughness'];base[sel]=p.get('baseColorFactor',[1,1,1,1])[:3];metal[sel]=p['metallicFactor'];rough[sel]=p['roughnessFactor']
 base[idx==0]=finish[0];base[idx==6]=finish[1]
 diffuse=np.ones_like(base)*.09; spec=np.ones_like(base)*.025
 for c,n,right,up,half,peak,col in lights:
  l=norm(c-px); d=np.linalg.norm(c-px,axis=-1);cos=np.maximum((N*l).sum(-1),0)
  diffuse+=cos[:,None]*col*peak*.09/(1+(d/.3)**2)[:,None]
  den=(refl*n).sum(-1);dist=((c-px)*n).sum(-1)/np.where(np.abs(den)>1e-8,den,1e-8);hit=px+refl*dist[:,None]-c
  a=(hit*right).sum(-1)/half[0];b=(hit*up).sum(-1)/half[1]
  # Finite near-panel shape and roughness spread. Approximation, not a Filament BRDF.
  feather=.13+rough*1.25; t=np.clip((1+feather-np.abs(a))/(2*feather),0,1); t=t*t*(3-2*t);q=np.clip((1+feather-np.abs(b))/(2*feather),0,1);q=q*q*(3-2*q)
  t=t*q*(dist>0)*(den>0)*np.clip(.78+.22*a,0,1)
  spec+=t[:,None]*col*peak
 F0=.04*(1-metal[:,None])+base*metal[:,None]; F=F0+(1-F0)*(1-ndv[:,None])**5
 out=base*(1-metal[:,None])*diffuse+spec*F
 # Small shoulder above 1, keep display-referred screen unchanged.
 out=np.clip(srgb(np.minimum(out,1)),0,1)
 screen=idx==1; st=uv[mask][screen]; xx=np.clip((st[:,0]*(source.shape[1]-1)).astype(int),0,source.shape[1]-1); yy=np.clip((st[:,1]*(source.shape[0]-1)).astype(int),0,source.shape[0]-1);out[screen]=source[yy,xx]
 bg[mask]=out;return Image.fromarray(np.uint8(np.clip(bg,0,1)*255))
styles={
 'paper':((.68,.66,.61),(.97,.95,.90),([.48,.49,.51],[.40,.38,.34]),[panel((-.28,.24,.27),(.13,.22),3.6,(1,.97,.9)),panel((.28,.03,.08),(.052,.22),6.,(1,1,1)),panel((-.10,.22,-.23),(.14,.2),3.8,(1,.96,.9))]),
 'noir':((.035,.048,.062),(.20,.23,.25),([.24,.26,.28],[.12,.14,.17]),[panel((-.21,.10,.25),(.075,.22),5,(.88,.95,1)),panel((.25,.06,.0),(.045,.23),6,(1,.88,.72)),panel((-.16,.06,-.22),(.095,.24),5,(.92,.97,1))]),
 'mineral':((.18,.28,.30),(.63,.75,.71),([.36,.41,.42],[.14,.25,.23]),[panel((-.18,.25,.23),(.14,.19),4.5,(.91,1,.96)),panel((.21,.05,.09),(.04,.21),5,(1,.98,.88)),panel((-.15,.1,-.25),(.16,.18),5,(.87,1,.95))])}
folder=(Path(__file__).resolve().parent/'output');folder.mkdir(exist_ok=True)
for name,style in styles.items():
 for view,(yaw,pitch,roll,fill,off) in {'hero':(34,-12,-13,.85,(0,.015)),'rear':(151,-12,12,.85,(0,.015))}.items():
  m,n,p,u,e,d=raster(yaw,pitch,roll,fill,off);im=shade(m,n,p,u,e,style);im.save(folder/f'{name}-{view}.png');print(name,view,'distance',round(d,3),'pixels',int((m>=0).sum()),flush=True)
