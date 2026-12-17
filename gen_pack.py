"""Ресурспак: объёмный барс из суставных частей, 3D-предметы и превью поз."""
import json, os, math, random, zipfile, shutil, hashlib
from PIL import Image, ImageDraw
NS="snowleopard"; OUT="resourcepack"; A=f"{OUT}/assets/{NS}"
shutil.rmtree(OUT, ignore_errors=True)
for d in ("items","models/item","textures/item"): os.makedirs(f"{A}/{d}")
def dump(p,o):
    with open(p,"w",encoding="utf-8") as f: json.dump(o,f,ensure_ascii=False)
def item(n): dump(f"{A}/items/{n}.json",{"model":{"type":"minecraft:model","model":f"{NS}:item/{n}"}})

GRAY=(142,138,129); BACK=(128,124,117); CREAM=(224,207,170); SPOT=(76,76,82); DARK=(52,50,54); NOSE=(92,94,104)
def noise(p,a=4):
    h=hashlib.md5(("%d,%d,%d"%tuple(round(v*2) for v in p)).encode()).digest()[0]
    return (h%(2*a+1))-a
def tone(c,d): return tuple(max(0,min(255,v+d)) for v in c)+(255,)

def spots(seed, lo, hi, n, r=(1.0,1.9), gap=3.6):
    """Угловатые пятна - случайные многоугольники в 3D, общие для всех граней."""
    rnd=random.Random(seed); out=[]
    for _ in range(4000):
        c=[rnd.uniform(lo[i],hi[i]) for i in range(3)]
        if any(math.dist(c,o[0])<gap for o in out): continue
        planes=[]
        for k in range(5):
            v=[rnd.gauss(0,1) for _ in range(3)]; m=math.hypot(*v)
            planes.append(([x/m for x in v], rnd.uniform(.55,1.15)))
        out.append((c,rnd.uniform(*r),planes))
        if len(out)>=n: break
    return out
def spotted(p,S):
    for c,r,planes in S:
        d=[p[i]-c[i] for i in range(3)]
        if sum(x*x for x in d)<(r*1.7)**2 and all(abs(sum(n[i]*d[i] for i in range(3)))<r*k for n,k in planes): return True
    return False

# Координаты части: x вбок, y вверх, z вперёд; (0,0,0) - сустав
def octa(x,y0,y1,z0,z1,c=1.5):
    """Скруглённое сечение из трёх перекрывающихся кубов."""
    return [((-x,y0+c,z0),(x,y1-c,z1)), ((-x+c,y0,z0),(x-c,y1,z1)), ((-x+c/2,y0+c/2,z0),(x-c/2,y1-c/2,z1))]

S={"body":spots(1,(-8,-3,-13),(8,8,12),95), "neck":spots(2,(-5,-1,-1),(5,6,9),16,(.8,1.3)),
   "head":spots(3,(-6,2,-3),(6,7,4),14,(.6,1.0),2.8), "leg":spots(4,(-4,-9,-4),(4,1,4),24,(.8,1.4),3)}

def c_body(p,f):
    x,y,z=p
    if y<-3.2 or (z>7 and y<2.5 and abs(x)<5): return CREAM
    base=BACK if y>3.5 else GRAY
    return SPOT if spotted(p,S["body"]) else base
def c_neck(p,f):
    x,y,z=p
    if y<-0.5: return CREAM
    return SPOT if spotted(p,S["neck"]) else GRAY
def c_leg(p,f):
    x,y,z=p
    return SPOT if spotted(p,S["leg"]) else GRAY
def c_paw(p,f):
    x,y,z=p
    if y<-5.4:
        if f=="north" and (abs(x-1)<.3 or abs(x+1)<.3): return (170,150,120)
        return CREAM
    return c_leg(p,f)
def c_tail(dark):
    def fn(p,f):
        x,y,z=p
        ring = int((-z)//2.6)%2==1
        return DARK if dark and -z>4 else (SPOT if ring else GRAY)
    return fn
def c_ear(p,f):
    x,y,z=p
    if f=="north": return CREAM if 3.2<abs(x)<5.8 and y<8.4 else DARK
    return DARK if y>8.2 else GRAY

def c_head(closed):
    def fn(p,f):
        x,y,z=p; ax=abs(x)
        if y<-1.2 or (y<0.8 and ax>3.2): return CREAM
        if f=="north" and z>4.4:
            # раскосые глаза с чёрной обводкой
            line = 2.3+(ax-1.6)*0.32
            if 1.4<=ax<=4.9:
                if closed:
                    if abs(y-line)<.45: return DARK
                    if .45<=y-line<1.0: return CREAM
                else:
                    if abs(y-line)<1.35 and not (abs(y-line)<.75 and 1.9<ax<4.3):
                        return DARK if y>line-1 else CREAM
                    if abs(y-line)<=.75:
                        return DARK if abs(ax-2.9)<.45 else (222,188,96)
            if 1.0<ax<1.7 and y<2.2: return DARK       # "слёзные" полоски
        return SPOT if y>3.6 and spotted(p,S["head"]) else GRAY
    return fn
def c_muzzle(p,f):
    x,y,z=p
    if f=="up" and abs(x)<1.2: return GRAY
    if y>0.2 and abs(x)<1.6 and z>7.6: return NOSE
    if f=="north":
        if abs(x)<.3 and -2<y<0.3: return DARK
        if abs(y+2-abs(x)*0.25)<.35 and abs(x)<2.6: return DARK
        if abs(y+.6)<.3 and 1.5<abs(x)<3 and int(abs(x)*4)%2==0: return (150,128,96)
    return CREAM
def c_plain(c): return lambda p,f: c

FACES=("north","south","east","west","up","down")
def point(face,lo,hi,s,r):
    """Точка грани модели (s,r от 0 до 1) в координатах модели."""
    X=lambda k:lo[0]+(hi[0]-lo[0])*k; Yt=hi[1]-(hi[1]-lo[1])*r; Z=lambda k:lo[2]+(hi[2]-lo[2])*k
    return {"north":(X(1-s),Yt,lo[2]),"south":(X(s),Yt,hi[2]),"west":(lo[0],Yt,Z(s)),"east":(hi[0],Yt,Z(1-s)),
            "up":(X(s),hi[1],Z(r)),"down":(X(s),lo[1],Z(1-r))}[face]
def m2l(m): return (8-m[0], m[1]-8, 8-m[2])

PARTS={}
def part(name, groups, size=512, res=3):
    atlas=Image.new("RGBA",(size,size)); x=y=row=0; elements=[]; tex=[]
    for boxes,color in groups:
        for a,b in boxes:
            lo=[8-b[0],8+a[1],8-b[2]]; hi=[8-a[0],8+b[1],8-a[2]]; faces={}
            for face in FACES:
                d=[hi[i]-lo[i] for i in range(3)]
                w,h={"north":(d[0],d[1]),"south":(d[0],d[1]),"east":(d[2],d[1]),"west":(d[2],d[1]),"up":(d[0],d[2]),"down":(d[0],d[2])}[face]
                w,h=max(1,round(w*res)),max(1,round(h*res))
                if x+w>size: x,y,row=0,y+row,0
                assert y+h<=size, name+": атлас переполнен"
                for i in range(w):
                    for j in range(h):
                        p=m2l(point(face,lo,hi,(i+.5)/w,(j+.5)/h))
                        atlas.putpixel((x+i,y+j), tone(color(p,face), noise(p)))
                faces[face]={"uv":[x*16/size,y*16/size,(x+w)*16/size,(y+h)*16/size],"texture":"#t"}
                x+=w; row=max(row,h)
            elements.append({"from":lo,"to":hi,"faces":faces})
    atlas.save(f"{A}/textures/item/{name}.png")
    t=f"{NS}:item/{name}"
    dump(f"{A}/models/item/{name}.json",{"textures":{"t":t,"particle":t},"elements":elements}); item(name)
    PARTS[name]=(elements,atlas)

part("leopard_body",[(octa(6.5,-6,6,-6,6,2),c_body),(octa(7.3,-6.5,7,3,11,2.5),c_body),(octa(7,-5.5,6.5,-12,-4,2.5),c_body)])
part("leopard_neck",[(octa(4.5,-3.5,4.5,-2,8,1.5),c_neck)])
head_boxes=lambda closed:[(octa(5.5,-3,6.5,-2,6,1.5),c_head(closed)), ([((-6.3,-2.5,-1),(6.3,1.5,4))],c_head(closed)),
    ([((-3.2,-3,6),(3.2,1.2,9)),((-1.4,1,6),(1.4,2.2,7.5))],c_muzzle),
    ([((2.6,5.5,0),(6.4,8.5,2)),((3.2,8.5,0),(5.8,9.6,2)),((-6.4,5.5,0),(-2.6,8.5,2)),((-5.8,8.5,0),(-3.2,9.6,2))],c_ear)]
part("leopard_head",head_boxes(False)); part("leopard_head_sleep",head_boxes(True))
part("leopard_jaw",[([((-2.4,-1.8,0),(2.4,0,5.5))],c_plain(CREAM)),([((-2,0,4),(-1.2,1.3,4.8)),((1.2,0,4),(2,1.3,4.8))],c_plain((250,246,232)))],256)
part("leopard_front_upper",[(octa(3,-9,2,-3,3.5,1),c_leg)],256)
part("leopard_back_upper",[(octa(3.2,-6,3,-4,4.5,1.5),c_leg),(octa(2.6,-9,-3,-3,3,1),c_leg)],256)
part("leopard_lower",[(octa(2.4,-6,1,-2.4,2.4,.8),c_leg),(octa(3,-8,-5.4,-2.6,4.6,.8),c_paw)],256)
part("leopard_tail",[(octa(2.7,-2.7,2.7,-8,.5,1),c_tail(False))],256)
part("leopard_tail_tip",[(octa(2.7,-2.7,2.7,-7,.5,1),c_tail(True)),([((-1.8,-1.8,-8.5),(1.8,1.8,-7))],c_plain(DARK))],256)

# ---------- 3D-предметы ----------
PAL={"outline":(24,52,92),"dark":(58,122,188),"mid":(116,196,236),"light":(230,251,255),"wood":(94,62,44),"wood2":(130,92,60),"silver":(176,192,208)}
pal=Image.new("RGBA",(16,16))
for i,(n,c) in enumerate(PAL.items()):
    for x in range(2):
        for y in range(2): pal.putpixel((i*2+x,y),c+(255,) if not (x and y) else tone(c,-10))
KEYS=list(PAL)
def tool(name, cubes):
    pal.save(f"{A}/textures/item/{name}.png")
    els=[]
    for lo,hi,c in cubes:
        u=KEYS.index(c)*2
        els.append({"from":list(lo),"to":list(hi),"faces":{f:{"uv":[u,0,u+2,2],"texture":"#t"} for f in FACES}})
    def tr(rz,t,s,ry): return {"rotation":[0,ry,rz],"translation":t,"scale":[s]*3}
    disp={"thirdperson_righthand":tr(10,[0,4,.5],.85,-90),"thirdperson_lefthand":tr(-100,[0,4,.5],.85,90),
          "firstperson_righthand":tr(-20,[1.13,3.2,1.13],.68,-90),"firstperson_lefthand":tr(-70,[1.13,3.2,1.13],.68,90),
          "gui":{"rotation":[0,-25,-45],"translation":[-2,-2,0],"scale":[.55]*3},
          "ground":{"translation":[0,3,0],"scale":[.5]*3},"fixed":{"rotation":[0,180,45],"scale":[.6]*3}}
    t=f"{NS}:item/{name}"
    dump(f"{A}/models/item/{name}.json",{"gui_light":"front","textures":{"t":t,"particle":t},"elements":els,"display":disp}); item(name)
    TOOLS[name]=cubes
TOOLS={}
def c(x0,x1,y0,y1,col,d=1.6): return ((x0,y0,8-d/2),(x1,y1,8+d/2),col)
grip=[c(7,9,-2,7,"wood",2),c(7.2,8.8,0,1,"wood2",2.3),c(7.2,8.8,3,4,"wood2",2.3),c(6.5,9.5,-4,-2,"dark",3)]
tool("snow_sword",grip+[c(3,13,7,9,"dark",3),c(2,4,8,11,"mid",2),c(12,14,8,11,"mid",2),c(7,9,7,9,"light",3.6),
    c(6,10,9,24,"mid",1.4),c(7.3,8.7,9,24,"light",2),c(5.4,6,10,23,"outline",.8),c(10,10.6,10,23,"outline",.8),
    c(6.5,9.5,24,26,"mid",1.2),c(7.2,8.8,26,28,"light",1),c(10,11.2,14,17,"light",1),c(4.8,6,18,20,"light",1)])
long=[c(7,9,-2,21,"wood",2),c(7.2,8.8,0,1,"wood2",2.3),c(7.2,8.8,3,4,"wood2",2.3),c(6.8,9.2,-3,-2,"silver",2.4)]
tool("ice_pickaxe",long+[c(6,10,19,24,"dark",3),c(2,6,20,23.5,"mid",2.2),c(10,14,20,23.5,"mid",2.2),c(-1,2,18,21.5,"mid",1.6),
    c(14,17,18,21.5,"mid",1.6),c(-2.5,-1,15.5,19,"light",1),c(17,18.5,15.5,19,"light",1),c(7,9,24,26,"light",2)])
tool("frost_axe",long+[c(5.5,10,17,24,"dark",2.8),c(10,13,16,25,"mid",2),c(13,15.5,14.5,26.5,"mid",1.4),
    c(15.5,16.5,15.5,25.5,"light",.8),c(3,5.5,19,22,"silver",1.6),c(7,9,24,27,"light",1.6)])
tool("blizzard_staff",long+[c(6,10,20,22,"silver",4),c(5,11,23,29,"mid",3),c(6,10,22,30,"dark",4),c(7,9,21,32,"light",2),
    c(3,4.5,27,28.5,"light",1.5),c(11.5,13,23,24.5,"light",1.5),c(2.5,4,21,22.5,"mid",1.5),c(12,13.5,29,30.5,"mid",1.5)])
tool("cold_shard",[c(5,11,4,11,"mid",4),c(6,10,11,14,"light",3),c(7,9,14,16,"light",2),c(6,10,1,4,"dark",3),c(3,6,3,8,"dark",2),c(11,13,6,10,"light",2)])

dump(f"{OUT}/pack.mcmeta",{"pack":{"description":"Снежный барс","min_format":75,"max_format":75}})
with zipfile.ZipFile("SnowLeopard-ResourcePack.zip","w",zipfile.ZIP_DEFLATED) as z:
    for root,_,files in os.walk(OUT):
        for fn in files:
            p=os.path.join(root,fn); z.write(p,os.path.relpath(p,OUT))

# ---------- позы (те же числа, что в LeopardBoss.java) ----------
# bodyY, bodyPitch, neck, head, headYaw, fUp, fLow, bUp, bLow, t1, t2, t3, t4, curl
POSES={
 "STAND":(19,0,-.75,0,0, .08,-.06,-.3,.3, -.7,-.25,.35,.6, .05),
 "SIT":  (13,-.75,-1.0,.05,0, 0,0,-1.45,1.0, -.9,-.1,0,0, .6),
 "LIE":  (6.5,0,-.7,0,0, 1.3,-1.55,-1.35,1.5, -.35,-.1,0,0, .55),
 "SLEEP":(6.5,0,.7,.15,.5, 1.3,-1.55,-1.35,1.5, -.35,-.1,0,0, .8),
 "LEAP": (19,.15,-.3,0,0, -1.2,-1.45,1.1,1.35, .25,.15,.1,.15, 0),
}
def Rx(v,a): x,y,z=v; return (x, y*math.cos(a)-z*math.sin(a), y*math.sin(a)+z*math.cos(a))
def Ry(v,a): x,y,z=v; return (x*math.cos(a)+z*math.sin(a), y, -x*math.sin(a)+z*math.cos(a))
def add(a,b): return tuple(i+j for i,j in zip(a,b))
def skeleton(p):
    by,bp,neck,hp,hy,fu,fl,bu,bl,*tail,curl=p
    body=(0,by,0); at=lambda o:add(body,Rx(o,bp))
    out=[("leopard_body",body,bp,0)]
    nj=at((0,2.5,9)); out.append(("leopard_neck",nj,neck,0))
    hj=add(nj,Rx((0,0,7),neck)); out.append(("leopard_head_sleep" if hy else "leopard_head",hj,hp,hy))
    out.append(("leopard_jaw",add(hj,Ry(Rx((0,-3,3),hp),hy)),hp,hy))
    for sx in (5.2,-5.2):
        for hip,up,low,name in (((sx,-3,8),fu,fl,"leopard_front_upper"),((sx,-3,-8),bu,bl,"leopard_back_upper")):
            j=at(hip); out.append((name,j,up,0)); out.append(("leopard_lower",add(j,Rx((0,-8,0),up)),low,0))
    j=at((0,2,-11))
    for i in range(4):
        yaw=curl*i; out.append(("leopard_tail_tip" if i==3 else "leopard_tail",j,tail[i],yaw))
        j=add(j,Ry(Rx((0,0,-7.3),tail[i]),yaw))
    return out

# ---------- превью ----------
def render(img, faces_list, cx, cy, scale, yaw, tilt):
    quads=[]
    def proj(p):
        v=Ry(p,yaw); v=Rx(v,tilt); return (cx+v[0]*scale, cy-v[1]*scale, v[2])
    for world,sample,w,h,light in faces_list:
        for i in range(w):
            for j in range(h):
                q=[proj(world(a/w,b/h)) for a,b in ((i,j),(i+1,j),(i+1,j+1),(i,j+1))]
                col=sample(i,j)
                quads.append((sum(v[2] for v in q)/4,[v[:2] for v in q],tuple(int(k*light) for k in col[:3])))
    d=ImageDraw.Draw(img)
    for _,q,col in sorted(quads,key=lambda v:v[0]): d.polygon(q,fill=col,outline=col)
LIGHT={"up":1.05,"down":.6,"north":.95,"south":.8,"east":.78,"west":.86}
def leopard_faces(pose):
    out=[]
    for name,joint,pitch,yaw in skeleton(POSES[pose]):
        els,atlas=PARTS[name]
        for el in els:
            for face,fd in el["faces"].items():
                u0,v0,u1,v1=[v*atlas.width/16 for v in fd["uv"]]; w,h=round(u1-u0),round(v1-v0)
                def world(s,r,el=el,face=face,joint=joint,pitch=pitch,yaw=yaw):
                    return add(joint,Ry(Rx(m2l(point(face,el["from"],el["to"],s,r)),pitch),yaw))
                def sample(i,j,u0=u0,v0=v0,atlas=atlas): return atlas.getpixel((int(u0)+i,int(v0)+j))
                out.append((world,sample,w,h,LIGHT[face]))
    return out
img=Image.new("RGB",(1500,1250),(226,220,208))
for pose,(cx,cy) in zip(POSES,((330,520),(830,520),(1250,520),(380,880),(1050,860))):
    render(img,leopard_faces(pose),cx,cy,8.5,math.radians(48),math.radians(14))
    ImageDraw.Draw(img).text((cx-20,cy+40),pose,fill=(60,60,60))
for n,(name,cubes) in enumerate(TOOLS.items()):
    faces=[]
    for lo,hi,col in cubes:
        for face in FACES:
            def world(s,r,lo=lo,hi=hi,face=face):
                q=point(face,lo,hi,s,r); x,y,z=q[0]-8,q[1]-13,q[2]-8
                a=math.radians(-38); return (x*math.cos(a)-y*math.sin(a), x*math.sin(a)+y*math.cos(a), z)
            faces.append((world,lambda i,j,col=col:PAL[col],1,1,LIGHT[face]))
    render(img,faces,170+n*290,1100,6.5,math.radians(28),math.radians(18))
img.save("preview.png")
