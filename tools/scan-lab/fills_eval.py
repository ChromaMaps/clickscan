import cv2, numpy as np, sys, glob
def evaluate(fn, n=24, verbose=False):
    R=[]
    for i in range(n):
        img=cv2.imread('fills/%02d.png'%i); gt=cv2.imread('fills/%02d_gt.png'%i,0).astype(np.float32)
        fm=cv2.imread('fills/%02d_fill.png'%i,0)>0; pm=cv2.imread('fills/%02d_pic.png'%i,0)>0
        E=fn(img); E=cv2.cvtColor(E,cv2.COLOR_BGR2GRAY).astype(np.float32) if E.ndim==3 else E.astype(np.float32)
        text=cv2.dilate((gt<120).astype(np.uint8)*(~pm).astype(np.uint8),np.ones((7,7),np.uint8))>0
        paper=(gt>=244)&~fm&~pm&~text
        paper=cv2.erode(paper.astype(np.uint8),np.ones((9,9),np.uint8))>0
        fl=fm&~text&(gt>150)
        tgt=255*gt/245
        R.append([np.abs(E[paper]-255).mean(), np.percentile(np.abs(E[paper]-255),98), np.abs(E[fl]-tgt[fl]).mean() if fl.any() else 0,
                  np.abs(E[pm]-tgt[pm]).mean() if pm.any() else np.nan, E[(gt<60)&~pm].mean()])
    R=np.array(R)
    if verbose: print(np.round(R,1))
    return np.nanmean(R,0)
