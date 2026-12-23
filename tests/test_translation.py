"""Short, deterministic translation checks. Live model runs are in language_sweep.py."""
import re
import pytest
from backend import translation as mt, writing
from backend.config import WEB

def test_translator_config_covers_every_menu_item():
    names=re.search(r"const langs='([^']+)'",(WEB/'pages.js').read_text('utf8')).group(1).split()[1:]
    assert list(mt.LANG)==names and len(names)==55
    assert [name for name in names if not mt.LANG[name]['code']]==['粤语','文言文']
    for rule in mt.LANG.values():
        re.compile(rule['script'])
        assert re.fullmatch(r'(?:[a-z]{2,3}(?:_Hant)?)?',rule['code'])

def test_orthography_preserves_context_and_non_chinese():
    src='头发和发票，皇后在后天出发。\n\n14:15 🌄'
    result=mt.translate(src,dict(target='繁体中文'),lambda *_:None)
    assert result['text']=='頭髮和發票，皇后在後天出發。\n\n14:15 🌄'
    assert result['model']=='OpenCC'
    assert mt.convert(result['text'],'简体中文')==src

def test_chunks_no_dropped_text():
    text='这场演出持续了 1.5 小时。'+'梅'*732+'🌄🌳\n\nIntroduction. This is the next section!'
    segments=mt.parts(text)
    assert max(map(len,segments))<=220
    assert any('1.5' in x for x in segments)
    assert ''.join(segments).replace(' ','')==text.replace(' ','')

def test_wrong_language_and_truncation_use_local_fallback(monkeypatch):
    for bad in ('','<unk>','hello '*9,'wrong script'):
        monkeypatch.setattr(mt.LocalTranslator,'ask',lambda *args:bad)
        monkeypatch.setattr(mt.model,'chat',lambda *a,**kw:'明日、駅で会いましょう')
        v=mt.translate('See you at the station tomorrow.',{'target':'日语'},lambda *_:None)
        assert v['text']=='明日、駅で会いましょう。' and v['model']=='Qwen'

def test_paragraphs_and_numbers_note(monkeypatch):
    monkeypatch.setattr(mt.LocalTranslator,'ask',lambda self,code,s:'共三位' if '3' in s else '我在路上')
    v=mt.translate('There are 3 of us.\n\nI am on the way.',{'target':'简体中文'},lambda *_:None)
    assert v['text']=='共三位。\n\n我在路上。'
    assert '数字' in v['note']
    assert mt.punctuation('It starts at 09:00 .','9:00 出发。','英语')=='It starts at 09:00.'

@pytest.mark.parametrize('value',['9:25','9時25分','০৯:২৫','٠٩: ٢٥','09.25','９：２５','九時二十五分','九點二五分'])
def test_local_times(value):
    assert mt.keep_times('09:25 出发',value)
    assert not mt.keep_times('19:25 出发',value)
    assert not mt.keep_times('09:25 和 11:15',value)

def test_time_of_day():
    assert mt.keep_times('09:25 and 17:45','下午五點三刻，上午九时二十五分')
    assert not mt.keep_times('09:25','晚上九时二十五分')
    assert mt.keep_times('00:30','凌晨十二点半')

def test_corrupt_output_and_bad_clocks_are_not_saved(monkeypatch):
    monkeypatch.setattr(mt.LocalTranslator,'ask',lambda *a:'¾ئ¾ئ۔')
    monkeypatch.setattr(mt.model,'chat',lambda *a,**kw:'موعد 10:45')
    with pytest.raises(ValueError,match='原文时间'):
        mt.translate('Leave at 18:30.',{'target':'乌尔都语'},lambda *_:None)
    assert not mt.acceptable('¾ئ¾ئ۔','hello','乌尔都语',mt.LANG['乌尔都语'])

def test_english_bridge_if_time_is_missing(monkeypatch):
    steps=[]
    def ask(self,code,s):
        steps.append(code)
        if code=='en':return 'We meet at 18:30 .'
        if 'meet' in s:return 'À 18:30, on se retrouve.'
        return 'On se voit demain.'
    monkeypatch.setattr(mt.LocalTranslator,'ask',ask)
    out=mt.translate('我们 18:30 见。',dict(source='简体中文',target='法语'),lambda *_:None)
    assert steps==['fr','en','fr'] and '18:30' in out['text']

@pytest.mark.parametrize('name,lang',[('中文','简体中文'),('英文','英语'),('韩文','韩语'),('俄罗斯语','俄语'),('法语','法语')])
def test_writing_form_aliases(monkeypatch,name,lang):
    def receive(text,args,progress):
        assert text=='待翻译的原文'
        return {'text':args['target']}
    monkeypatch.setattr(mt,'translate',receive)
    assert writing.generate('translate',{'翻译文章':'待翻译的原文','语言':name})==lang
