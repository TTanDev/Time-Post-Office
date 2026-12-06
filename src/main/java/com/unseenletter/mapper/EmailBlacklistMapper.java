package com.unseenletter.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.unseenletter.entity.EmailBlacklist;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface EmailBlacklistMapper extends BaseMapper<EmailBlacklist> {
}
