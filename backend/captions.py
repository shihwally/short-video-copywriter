"""Correct only one-character near matches to explicit Chinese terms, then split long subtitles."""
import json
import re
from pathlib import Path
from functools import lru_cache


@lru_cache(maxsize=1)
def phone_codes():
    return json.loads(Path(__file__).with_name('term_codes.json').read_text('utf-8'))


def terms_from_tags(text):
    return ' '.join(re.findall(r'[#＃]\s*([\u4e00-\u9fff]{4,16})(?![\u4e00-\u9fff])',text[:5000])[:24])


class Terms:
    def __init__(self,terms):
        self.terms=sorted(set(re.findall(r'(?<![\u4e00-\u9fff])[\u4e00-\u9fff]{4,16}(?![\u4e00-\u9fff])',str(terms)[:1200])[:32]),key=lambda t:(-len(t),t))
        self.touched={}

    def fix(self,text):
        if not self.terms:return text
        codes=phone_codes()
        out=[];i=0
        while i<len(text):
            options=[]
            for term in self.terms:
                span=text[i:i+len(term)]
                if len(span)!=len(term):continue
                if term==span:
                    options=[term];break
                diff=[(a,b) for a,b in zip(span,term) if a!=b]
                if len(diff)==1 and codes.get(diff[0][0]) and codes.get(diff[0][0])==codes.get(diff[0][1]):
                    options.append(term)
            if len(options)==1:
                value=options[0]
                if value!=text[i:i+len(value)]:self.touched[value]=self.touched.get(value,0)+1
                out.append(value);i+=len(value)
            else:out.append(text[i]);i+=1
        return ''.join(out)

    def note(self):
        return ('已参考术语“'+'、'.join(self.touched)+'”校正 '+str(sum(self.touched.values()))+' 处同音字，请核对。') if self.touched else ''


def split_cues(start,end,text):
    """Keep the supplied time range and refine long VAD cues at natural breaks."""
    width=lambda c:1 if ord(c)<128 else 2
    points=[0]
    for c in text:points.append(points[-1]+width(c))
    at=0;previous=start;total=max(1,points[-1])
    while total-points[at]>46 and end-previous>=1400:
        best=None
        for j in range(at+1,len(text)):
            w=points[j]-points[at]
            if w>46:break
            if w<15 or total-points[j]<12:continue
            prev,after=text[j-1:j+1]
            if after in '，、。！？,.?!：；;”」':continue
            score=abs(w-34)
            if prev in '。？！!?；;':score-=28
            elif prev in '，、,：: ':score-=16
            elif prev.isascii() and after.isascii() and prev.isalnum() and after.isalnum():score+=40
            if not best or best[0]>score:best=(score,j)
        if not best:break
        j=best[1];stamp=max(previous+550,min(end-550,start+round((end-start)*points[j]/total)))
        if text[at:j].strip():yield previous,stamp,text[at:j].strip()
        previous,at=stamp,j
    if text[at:].strip():yield previous,end,text[at:].strip()
