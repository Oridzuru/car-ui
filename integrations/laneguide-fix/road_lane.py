"""编译普通车道引导视图并接入导航回调。"""
from pathlib import Path
import re

PRESENTER = 'smali_classes10/com/autosdk/drive/navi/presenter/BaseNaviPresenter.smali'
NAVIGATION = 'smali_classes10/com/autosdk/drive/navi/presenter/NaviPresenter.smali'
LISTENER = 'smali_classes10/spi/en0.smali'
ROAD_DEX = 'classes18.dex'
VIEW = 'Lcom/autonavi/portable/RoadLaneView;'
BASE = 'Lcom/autosdk/drive/navi/presenter/BaseNaviPresenter;'
NAV = 'Lcom/autosdk/drive/navi/presenter/NaviPresenter;'
HIDE = f'invoke-static {{p0}}, {VIEW}->hide(Ljava/lang/Object;)V'


def compile_road_lane(work: Path) -> bytes:
    from project import ANDROID, BT, JAVA_HOME, run

    src = Path(__file__).resolve().parent / 'src/com/autonavi/portable'
    classes, dex = work / 'classes', work / 'dex'
    classes.mkdir(parents=True)
    dex.mkdir()
    run([JAVA_HOME / 'bin/javac', '-encoding', 'UTF-8', '-source', '8', '-target', '8',
         '-Xlint:-options', '-g:none', '-cp', ANDROID, '-d', classes,
         src / 'LaneModel.java', src / 'LaneProjection.java', src / 'EmulatorReplay.java',
         src / 'RoadLaneView.java', src / 'PortableTripTracker.java'])
    run([BT / 'd8', '--min-api', '24', '--lib', ANDROID, '--output', dex,
         *sorted(classes.rglob('*.class'))])
    return (dex / 'classes.dex').read_bytes()


# 仅替换原包中两处失效的反射调用，保留原厂箭头条和缓存。
SHOW = f"""    .locals 6

    const-string v3, "native"

    iget-object v0, p0, {BASE}->laneControl:Lcom/autosdk/drive/navi/presenter/LaneControl;

    if-eqz v0, :cond_sd

    iget-boolean v0, v0, Lcom/autosdk/drive/navi/presenter/LaneControl;->c:Z

    if-nez v0, :cond_return

    :cond_sd
    const-string v3, "preference"

    new-instance v0, Lcom/autosdk/common/storage/MapSharePreference;

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;->laneNavi:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;

    invoke-direct {{v0, v1}}, Lcom/autosdk/common/storage/MapSharePreference;-><init>(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceName;)V

    sget-object v1, Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;->laneOpen:Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;

    const/4 v2, 0x1

    invoke-virtual {{v0, v1, v2}}, Lcom/autosdk/common/storage/MapSharePreference;->d(Lcom/autosdk/common/storage/MapSharePreference$SharePreferenceKeyEnum;Z)Z

    move-result v0

    if-eqz v0, :cond_return

    const-string v3, "owner"

    iget-object v0, p0, Lspi/cd1;->mMvpView:Lspi/fd1;

    if-eqz v0, :cond_return

    invoke-interface {{v0}}, Lspi/fd1;->getView()Landroid/view/View;

    move-result-object v1

    iget-object v2, p1, Lcom/autonavi/gbl/guide/model/LaneInfo;->backLane:Ljava/util/ArrayList;

    iget-object v3, p1, Lcom/autonavi/gbl/guide/model/LaneInfo;->frontLane:Ljava/util/ArrayList;

    iget-object v4, p1, Lcom/autonavi/gbl/guide/model/LaneInfo;->backLaneType:Ljava/util/ArrayList;

    invoke-virtual {{p0}}, {BASE}->isLongPreviewMode()Z

    move-result v5

    if-nez v5, :cond_mask

    invoke-virtual {{p0}}, {BASE}->getPreviewMode()Z

    move-result v5

    :cond_mask

    move-object v0, p0

    invoke-static/range {{v0 .. v5}}, {VIEW}->show(Ljava/lang/Object;Landroid/view/View;Ljava/util/List;Ljava/util/List;Ljava/util/List;Z)V

    return-void

    :cond_return
    {HIDE}

    const-string v0, "RoadLaneView"

    invoke-static {{v0, v3}}, Landroid/util/Log;->d(Ljava/lang/String;Ljava/lang/String;)I

    return-void"""


def _replace(text: str, anchor: str, new: str) -> str:
    if text.count(anchor) != 1:
        raise RuntimeError(f'Unexpected navigation anchor: {anchor[:80]}')
    return text.replace(anchor, new, 1)


def patch_presenter(text: str) -> str:
    for method, marker, body in [
        ('showLaneInfo', 'setSdLaneInfo', SHOW),
        ('hideLine', 'hideKLaneInfo', f'    .locals 0\n\n    {HIDE}\n\n    return-void'),
    ]:
        match = re.search(rf'^\.method private {method}\(.*?\)V\n(.*?)\n\.end method', text, re.M | re.S)
        if not match or f'"{marker}"' not in match[1] or '"com.autosdk.sr.SDSRUtils"' not in match[1]:
            raise RuntimeError(f'Unexpected SD reflection bridge: {method}')
        text = _replace(text, match[1], body)
    for method in ('onHideNaviLaneInfo', 'onDestroyView', 'onStop', 'onNaviStop', 'showPreview', 'onShowCrossImage'):
        match = re.search(rf'^\.method public (?:declared-synchronized )?{method}\([^\n]*\)V\n    \.locals \d+\n', text, re.M)
        if not match:
            raise RuntimeError(f'Missing navigation lifecycle method: {method}')
        hook = HIDE
        if method in ('showPreview', 'onShowCrossImage'):
            hook = f'invoke-static {{p0}}, {VIEW}->pause(Ljava/lang/Object;)V'
        text = _replace(text, match[0], f'{match[0]}\n    {hook}\n')
    anchor = '    iget v6, v6, Lcom/autonavi/gbl/guide/model/TimeAndDist;->dist:I\n\n    int-to-long v13, v6'
    # 单独使用局部寄存器读取路口距离，原厂 v6 始终保留整条路线的剩余距离。
    marker = '.method private resetCarPosition()V'
    progress = f""".method private progressLane(IZ)V
    .locals 4

    iget-object v0, p0, {BASE}->mCurNaviInfo:Lcom/autonavi/gbl/guide/model/NaviInfo;

    iget-wide v1, v0, Lcom/autonavi/gbl/guide/model/NaviInfo;->pathID:J

    :try_start_segment
    iget-object v0, v0, Lcom/autonavi/gbl/guide/model/NaviInfo;->NaviInfoData:Ljava/util/ArrayList;

    if-eqz v0, :cond_progress

    invoke-virtual {{v0}}, Ljava/util/ArrayList;->isEmpty()Z

    move-result v3

    if-nez v3, :cond_progress

    const/4 v3, 0x0

    invoke-virtual {{v0, v3}}, Ljava/util/ArrayList;->get(I)Ljava/lang/Object;

    move-result-object v0

    check-cast v0, Lcom/autonavi/gbl/guide/model/NaviInfoPanel;

    iget-object v0, v0, Lcom/autonavi/gbl/guide/model/NaviInfoPanel;->segmentRemain:Lcom/autonavi/gbl/guide/model/TimeAndDist;

    iget v0, v0, Lcom/autonavi/gbl/guide/model/TimeAndDist;->dist:I
    :try_end_segment
    .catch Ljava/lang/RuntimeException; {{:try_start_segment .. :try_end_segment}} :catch_segment

    if-ltz v0, :cond_progress

    move p1, v0

    goto :goto_progress

    :catch_segment
    move-exception v0

    :cond_progress
    :goto_progress
    invoke-static {{p0, p1, v1, v2, p2}}, {VIEW}->progress(Ljava/lang/Object;IJZ)V

    return-void
.end method

"""
    text = _replace(text, marker, progress + marker)
    update = f"""    invoke-static {{v0}}, {VIEW}->hasGuidance(Ljava/lang/Object;)Z

    move-result v13

    if-eqz v13, :cond_no_guidance

    instance-of v15, v0, {NAV}

    if-eqz v15, :cond_sd_preview

    move-object v15, v0

    check-cast v15, {NAV}

    invoke-virtual {{v15}}, {NAV}->allowEnterLane()Z

    move-result v15

    xor-int/lit8 v15, v15, 0x1

    if-nez v15, :cond_sd_update

    iget-object v15, v0, {BASE}->crossImageController:Lcom/autosdk/drive/navi/presenter/CrossImageController;

    if-eqz v15, :cond_sd_preview

    invoke-virtual {{v0}}, {BASE}->isShowingCrossImage()Z

    move-result v15

    goto :goto_sd_update

    :cond_sd_preview
    invoke-virtual {{v0}}, {BASE}->getPreviewMode()Z

    move-result v15

    :cond_sd_update
    :goto_sd_update

    invoke-direct {{v0, v6, v15}}, {BASE}->progressLane(IZ)V

    :cond_no_guidance
    int-to-long v13, v6"""
    return _replace(text, anchor, anchor.replace('    int-to-long v13, v6', update))


def patch_navigation(text: str) -> str:
    # 子类重写了 onStop，未调用父类。
    anchor = '.method public onStop()V\n    .locals 4\n\n    const/4 v0, 0x0'
    return _replace(text, anchor, anchor.replace('    const/4', f'    {HIDE}\n\n    const/4'))


def patch_listener(text: str) -> str:
    # 保留原厂高清车道切换决策。
    anchor = '    iput-boolean p1, v2, Lcom/autosdk/drive/navi/presenter/LaneControl;->c:Z'
    if VIEW in text:
        raise RuntimeError('Lane listener already patched')
    return _replace(text, anchor, f"""{anchor}

    if-eqz p1, :cond_keep_sd

    invoke-static {{v1}}, {VIEW}->hide(Ljava/lang/Object;)V

    :cond_keep_sd""")
