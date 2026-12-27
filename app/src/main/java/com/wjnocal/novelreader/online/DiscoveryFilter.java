package com.wjnocal.novelreader.online;

import java.util.Arrays;

public final class DiscoveryFilter {
    public static final String[] FIELDS={"题材","状态","地区","译文","排序"};
    public static final String[][] OPTIONS={
        {"全部题材","恋爱","校园","冒险","奇幻","悬疑","日常","动作","喜剧"},
        {"全部状态","连载中","已完结","暂停"},
        {"全部地区","日本","韩国","中国","其他"},
        {"中文","简中","繁中","英文","日文"},
        {"默认排序","热度","更新时间","评分"}
    };
    public static final String[] GENRES={"","Romance","School Life","Adventure","Fantasy","Mystery","Slice of Life","Action","Comedy"};
    private static final String[] TAGS={"","423e2eae-a7a2-4a8b-ac03-a8351462d71d","caaa44eb-cd40-4177-b930-79d3ef2afe87",
            "87cc87cd-a395-47af-b27a-93258283bbc6","cdc58593-87dd-415e-bbc0-2ec27bf404cc","ee968100-4191-4968-93d3-f82d72be7e46",
            "e5301a23-ebd9-49dd-a0cb-2add944c7fe9","391b0423-d847-456f-aff0-8b0cfc03066b","4d32cc48-9f00-4cca-9b5a-a839f0764984"};
    private static final String[] STATES={"","ongoing","completed","hiatus"};
    private static final String[] REGIONS={"","ja","ko","zh"};
    private static final String[] LANGS={"","zh","zh-hk","en","ja"};
    public final int[] choice=new int[5];
    public DiscoveryFilter copy() {
        DiscoveryFilter result=new DiscoveryFilter();
        System.arraycopy(choice,0,result.choice,0,choice.length);
        return result;
    }
    public boolean active(){for(int n:choice) if(n!=0)return true; return false;}
    public String parameters(){
        String s=choice[3]==0?"&availableTranslatedLanguage[]=zh&availableTranslatedLanguage[]=zh-hk":
                "&availableTranslatedLanguage[]="+LANGS[choice[3]];
        if(choice[0]>0)s+="&includedTags[]="+TAGS[choice[0]];
        if(choice[1]>0)s+="&status[]="+STATES[choice[1]];
        if(choice[2]==4)s+="&excludedOriginalLanguage[]=ja&excludedOriginalLanguage[]=ko&excludedOriginalLanguage[]=zh";
        else if(choice[2]>0)s+="&originalLanguage[]="+REGIONS[choice[2]];
        return s;
    }
    public static String state(String status){
        int i=Arrays.asList(STATES).indexOf(status);
        return i>0?OPTIONS[1][i]:"cancelled".equals(status)?"已终止":"";
    }
}
