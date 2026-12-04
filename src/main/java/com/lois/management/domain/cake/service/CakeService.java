package com.lois.management.domain.cake.service;

import com.lois.management.domain.cake.Cake;
import com.lois.management.domain.cake.mapper.CakeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class CakeService {
    private final CakeMapper cakeMapper;


    public List<String> getAllFlavors() {
        return cakeMapper.findAllFlavors();
    }

    // TODO: 조회 캐싱 검토 - 사진 예약 분석마다 호출되지만 케이크 목록은 거의 바뀌지 않음
    public List<Cake> findAllIdFlavor() {
        return cakeMapper.findAllIdFlavor();

    }

    public List<Cake> findFlavorsForDashboard() {
        return cakeMapper.findFlavorsForDashboard();
    }
}
