"""Boundary and transcript-preservation checks for phone and desktop subtitle exports."""
import re
import pytest
from backend.captions import Terms,split_cues,terms_from_tags

def test_terms_require_a_specific_unambiguous_reference():
    terms=Terms(terms_from_tags('夜景 #人工智能 # 短视频制作＃机器学习 #天气'))
    text='运用人工只能分析天气。'
    assert terms.fix(text)=='运用人工智能分析天气。'
    assert '1 处' in terms.note()
    assert terms.fix('运用人工智能分析天气。')=='运用人工智能分析天气。'
    assert terms.fix('运用人工系统分析天气。')=='运用人工系统分析天气。'
    assert Terms('').fix(text)==text
    assert Terms('天气').fix('天汽')=='天汽'
    assert Terms('人工智能 人工只能').fix('人工只能')=='人工只能'
    assert Terms('人工智能 人工只能').fix('人工纸能')=='人工纸能'

@pytest.mark.parametrize('sentence',[
    '春天来了，河边的柳树发芽了。今天我们一起去公园散步。',
    '轮到我发言的时候，我拿出一本红色的小册子。这本书很特别，因为这是我和朋友交换来的礼物。我希望有一天也能说出里面的故事。',
    'A train is moving across the valley. The travelers on board are enjoying the view of the river.',
    '孩子们都去公园玩了。' * 14,
    '路'*200,'最后一点，回家吧。','开头🎨 回忆每一个场景。'*9])
def test_refine_preserves_text_and_bounds(sentence):
    rows=list(split_cues(1902,15766,sentence))
    assert rows[0][0]==1902 and rows[-1][1]==15766
    assert all(hi>lo and t.strip() for lo,hi,t in rows)
    assert all(x[1]==y[0] for x,y in zip(rows,rows[1:]))
    assert re.sub(r'\s+','',''.join(tx for _,_,tx in rows))==re.sub(r'\s+','',sentence)
    if len(sentence)>55:assert len(rows)>1
